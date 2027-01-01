package com.jkbootup.search.leaf;

import com.jkbootup.search.SearchProperties;
import com.jkbootup.search.core.index.CommitStore;
import com.jkbootup.search.core.index.MergePolicy;
import com.jkbootup.search.core.index.ShardIndex;
import com.jkbootup.search.core.index.Snapshot;
import com.jkbootup.search.core.query.CollectionStats;
import com.jkbootup.search.core.query.QueryParser;
import com.jkbootup.search.core.query.SearchResult;
import com.jkbootup.search.core.query.ShardSearcher;
import com.jkbootup.search.core.snippet.SnippetMaker;
import com.jkbootup.search.core.spell.SpellChecker;
import com.jkbootup.search.store.PageLog;
import com.jkbootup.search.wire.Wire;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** One copy of one shard: answers searches from memory and disk, and follows the page log with one background thread. */
@Service
@ConditionalOnProperty(name = "search.role", havingValue = "leaf")
public class LeafService {
    private static final Logger log = LoggerFactory.getLogger(LeafService.class);

    /** The leaf has no free place before the caller's deadline. Saying so at once lets the root ask another copy. */
    public static final class Busy extends RuntimeException { Busy() { super("no free search place"); } }

    private final SearchProperties.Leaf conf;
    private final PageLog pages;
    private final ShardIndex index;
    private final Semaphore places;
    private final Timer searches;
    private final Thread follower, merger;
    private volatile boolean running = true, caughtUp;
    private volatile long head;
    private volatile Wire.Fault fault = new Wire.Fault(0, 0);

    public LeafService(SearchProperties props, PageLog pages, MeterRegistry metrics) {
        this.conf = props.leaf();
        this.pages = pages;
        this.index = ShardIndex.open(new CommitStore(conf.directory()), MergePolicy.standard());
        this.places = new Semaphore(conf.searchThreads() > 0 ? conf.searchThreads() : Runtime.getRuntime().availableProcessors(), true);
        this.searches = Timer.builder("search.leaf").description("time to search one shard").register(metrics);
        metrics.gauge("search.leaf.lag", this, s -> s.head - s.index.sequence());
        metrics.gauge("search.leaf.segments", index, i -> i.snapshot().parts().size());
        metrics.gauge("search.leaf.pages", index, i -> i.snapshot().livePages());
        metrics.gauge("search.leaf.bytes", index, i -> i.snapshot().bytes());
        log.info("shard {} opened with {} pages at change {}", conf.shard(), index.snapshot().livePages(), index.sequence());
        this.follower = Thread.ofPlatform().name("log-follower").start(this::follow);
        this.merger = Thread.ofPlatform().name("merger").daemon().priority(Thread.MIN_PRIORITY).start(this::merge);
    }

    // ---------- following the log ----------

    private void follow() {
        long refreshed = System.nanoTime(), saved = refreshed, ranked = 0;
        boolean rankedOnce = false, troubled = false;
        while (running) {
            try {
                List<PageLog.Change> changes = pages.after(conf.shard(), index.sequence(), conf.batch());
                for (PageLog.Change c : changes) { if (c.deleted()) index.delete(c.pageId(), c.sequence()); else index.put(c.page(), c.sequence()); }
                head = Math.max(pages.head(conf.shard()), index.sequence());
                long now = System.nanoTime();
                if (!rankedOnce || now - ranked > conf.rankPoll().toNanos()) { loadRanks(); ranked = now; rankedOnce = true; }
                boolean behind = changes.size() == conf.batch();
                // While catching up, larger segments are built: 2 000 pages at once instead of whatever a second brings.
                if (behind ? index.buffered() >= 2000 : now - refreshed > conf.refresh().toNanos() || !caughtUp) { index.refresh(); refreshed = now; }
                if (now - saved > conf.commit().toNanos()) { index.commit(); saved = now; }
                if (!caughtUp && !behind && head - index.sequence() <= conf.maxLag()) { index.commit(); warmUp(); caughtUp = true; log.info("caught up at change {}", index.sequence()); }
                troubled = false;
                if (!behind) Thread.sleep(conf.poll().toMillis());
            } catch (InterruptedException e) {
                break;
            } catch (RuntimeException e) {
                if (!troubled) log.warn("cannot follow the page log, will keep trying; searches go on: {}", e.getMessage());
                troubled = true;
                // With an index from disk the leaf is useful without the database. An empty one is not.
                if (index.snapshot().livePages() > 0 && !caughtUp) { warmUp(); caughtUp = true; }
                try { Thread.sleep(1000); } catch (InterruptedException stop) { break; }
            }
        }
        index.commit();
    }

    /**
     * The virtual machine translates code only after it has run many times. Without this the first readers would meet a leaf that is ten times slower than
     * usual and miss the deadline. So the leaf searches for words of its own dictionary for a moment before it calls itself ready.
     */
    private void warmUp() {
        Snapshot s = index.snapshot();
        if (s.livePages() == 0) return;
        com.jkbootup.search.core.index.Segment words = s.parts().getFirst().segment();
        java.util.SplittableRandom random = new java.util.SplittableRandom(1);
        long end = System.nanoTime() + conf.warmUp().toNanos();
        int searches = 0;
        while (running && System.nanoTime() < end) {
            String text = words.term(random.nextInt(words.termCount())) + " the " + words.term(random.nextInt(words.termCount()));
            var query = QueryParser.parse(text, searches++ % 2 == 0 ? QueryParser.Mode.ANY : QueryParser.Mode.ALL);
            SearchResult r = new ShardSearcher(s).search(query, 20, CollectionStats.of(s, query.scored()), () -> false);
            snippets(new Wire.SnippetCall(r.hits().stream().limit(5).map(h -> h.pageId()).toList(), query.scored()));
        }
        log.info("warmed up with {} searches", searches);
    }

    private void loadRanks() {
        pages.rankVersion().ifPresent(v -> { if (v != index.priorVersion()) { index.setPriors(pages.priors(conf.shard(), v)); log.info("ranks version {}", v); } });
    }

    private void merge() {
        while (running) {
            try {
                if (!index.mergeOnce()) Thread.sleep(500);
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                log.error("merge failed", e);
                try { Thread.sleep(5000); } catch (InterruptedException stop) { return; }
            }
        }
    }

    @PreDestroy void stop() throws InterruptedException {
        running = false;
        follower.interrupt();
        merger.interrupt();
        follower.join(10_000);
    }

    // ---------- answering ----------

    public Wire.SearchAnswer search(Wire.SearchCall call) {
        long start = System.nanoTime(), end = start + call.budgetMs() * 1_000_000;
        slowDown();
        take(end - System.nanoTime());
        try {
            Snapshot s = index.snapshot();
            CollectionStats own = CollectionStats.of(s, call.query().scored());
            SearchResult r = new ShardSearcher(s).search(call.query(), call.k(), call.stats() == null ? own : call.stats(), () -> System.nanoTime() > end);
            return new Wire.SearchAnswer(r.hits(), r.matched(), r.exact(), r.complete(), r.scored(), r.blocks(), s.sequence(), own);
        } finally {
            places.release();
            searches.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        }
    }

    /** Searching is pure computation: more searches at once than processors only makes every one of them slower. */
    private void take(long nanos) {
        try {
            if (!places.tryAcquire(Math.max(0, nanos), TimeUnit.NANOSECONDS)) throw new Busy();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Busy();
        }
    }

    public CollectionStats stats(Set<String> terms) { return CollectionStats.of(index.snapshot(), terms); }

    public Wire.SnippetAnswer snippets(Wire.SnippetCall call) {
        return new Wire.SnippetAnswer(call.pageIds().stream().flatMap(id -> index.page(id).stream())
                .map(p -> new Wire.Snippet(p.pageId(), p.url(), p.site(), SnippetMaker.title(p.title(), call.terms()), SnippetMaker.snippet(p.body(), call.terms()), p.crawledAt())).toList());
    }

    public Wire.SuggestAnswer suggest(String word) { return new Wire.SuggestAnswer(SpellChecker.suggest(index.snapshot(), word, 50)); }

    public Wire.Status status() {
        Snapshot s = index.snapshot();
        long sequence = index.sequence();
        return new Wire.Status(conf.shard(), caughtUp, sequence, s.sequence(), index.committed(), head, Math.max(0, head - s.sequence()), s.livePages(), s.deadPages(), s.parts().size(), s.bytes(), index.priorVersion());
    }

    public boolean ready() { return caughtUp; }

    public void fault(Wire.Fault f) { this.fault = f; }

    private void slowDown() {
        Wire.Fault f = fault;
        if (f.delayMs() > 0 && java.util.concurrent.ThreadLocalRandom.current().nextDouble() < f.probability())
            try { Thread.sleep(f.delayMs()); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
