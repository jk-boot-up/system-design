package com.jkbootup.search.root;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.jkbootup.search.SearchProperties;
import com.jkbootup.search.core.query.CollectionStats;
import com.jkbootup.search.core.query.Hit;
import com.jkbootup.search.core.query.Query;
import com.jkbootup.search.core.query.QueryParser;
import com.jkbootup.search.core.spell.SpellChecker;
import com.jkbootup.search.wire.Wire;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Takes a query, asks every shard within one deadline, and puts the answer together. Keeps nothing but a cache, so any number of roots can run. */
@Service
@ConditionalOnProperty(name = "search.role", havingValue = "root")
public class RootService {
    public static final class Overloaded extends RuntimeException { Overloaded() { super("too many searches at once"); } }
    public static final class NothingAnswered extends RuntimeException { NothingAnswered() { super("no shard answered before the deadline"); } }

    /** Asking for page 100 makes every shard collect 1 000 hits and the root merge them all; nobody reads that far. */
    static final int DEEPEST = 200;

    private final Fanout fanout;
    private final LeafClient leaves;
    private final long deadlineNanos;
    private final boolean hedging;
    private final Semaphore places;
    private final AsyncCache<String, SearchResponse> cache;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon().name("deadlines").factory());
    private final Timer fresh, hits;
    private final Counter partial, rejected;

    public RootService(SearchProperties props, ObjectMapper json, MeterRegistry metrics) {
        SearchProperties.Root conf = props.root();
        if (conf.replicas().size() != props.shards()) throw new IllegalArgumentException("SEARCH_REPLICAS names " + conf.replicas().size() + " shards, SEARCH_SHARDS says " + props.shards());
        List<List<Replica>> shards = java.util.stream.IntStream.range(0, props.shards()).mapToObj(s -> java.util.Arrays.stream(conf.replicas().get(s).split("\\|")).map(a -> new Replica(a.strip(), s)).toList()).toList();
        timer.setRemoveOnCancelPolicy(true);                      // nearly every timer is cancelled; keeping them would fill the queue
        Counter hedges = metrics.counter("search.hedges", "result", "sent"), won = metrics.counter("search.hedges", "result", "won"), failed = metrics.counter("search.leaf.failures");
        this.fanout = new Fanout(shards, conf.hedgeShare(), System::nanoTime, (nanos, task) -> {
            ScheduledFuture<?> f = timer.schedule(task, nanos, TimeUnit.NANOSECONDS);
            return () -> f.cancel(false);
        }, new Fanout.Listener() {
            public void hedged() { hedges.increment(); }
            public void hedgeWon() { won.increment(); }
            public void failed() { failed.increment(); }
        });
        this.leaves = new LeafClient(json, props.internalToken());
        this.deadlineNanos = conf.deadline().toNanos();
        this.hedging = conf.hedging();
        this.places = new Semaphore(conf.maxConcurrent());
        this.cache = Caffeine.newBuilder().maximumWeight(conf.cacheBytes().toBytes()).weigher(RootService::bytes).expireAfterWrite(conf.cacheTtl()).buildAsync();
        this.fresh = Timer.builder("search.request").tag("cached", "false").register(metrics);
        this.hits = Timer.builder("search.request").tag("cached", "true").register(metrics);
        this.partial = metrics.counter("search.partial");
        this.rejected = metrics.counter("search.rejected");
        for (int s = 0; s < shards.size(); s++) for (Replica r : shards.get(s))
            metrics.gauge("search.replica.in.flight", io.micrometer.core.instrument.Tags.of("shard", "" + s, "replica", r.address), r, Replica::inFlight);
    }

    @PreDestroy void stop() { timer.shutdownNow(); threads.shutdown(); leaves.close(); }

    // ---------- the way of a query ----------

    public SearchResponse search(SearchRequest r) {
        long start = System.nanoTime();
        Query query = QueryParser.parse(r.text(), r.mode());
        if (query.isEmpty()) throw new IllegalArgumentException("the query has no word to search for");
        if (!r.cache()) return measured(run(r, query, start), start);

        String key = query.canonical() + " " + r.from() + "+" + r.size() + (r.globalStats() ? " g" : "");
        boolean[] mine = {false};
        // Equal queries that arrive while the first is still running wait for its answer: a sudden favourite costs one search, not a thousand.
        CompletableFuture<SearchResponse> f = cache.get(key, (k, e) -> { mine[0] = true; return CompletableFuture.supplyAsync(() -> run(r, query, start), threads); });
        SearchResponse answer;
        try {
            answer = f.join();
        } catch (java.util.concurrent.CompletionException e) {
            throw e.getCause() instanceof RuntimeException cause ? cause : e;
        }
        if (mine[0]) {
            if (answer.partial()) cache.synchronous().invalidate(key);   // a bad moment must not be served for ten seconds
            return measured(answer, start);
        }
        hits.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        return answer.asCached(ms(start));
    }

    /** About what an answer takes in memory. Answers differ in size, and a limit on their number would say nothing about the heap. */
    private static int bytes(String key, SearchResponse a) {
        int n = 1_000 + 2 * key.length();
        for (SearchResponse.Result r : a.results()) n += 300 + r.url().length() + r.title().length() + r.snippet().length();
        return n;
    }

    private SearchResponse measured(SearchResponse a, long start) {
        fresh.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        if (a.partial()) partial.increment();
        return a;
    }

    /** One round of all shards. */
    private record Round(Query query, List<ResultMerger.Found> found, CollectionStats stats, long matched, boolean exact, boolean complete, int answered, long scored, long blocks, int hedges, int won) { }

    /**
     * Waits a moment for a free place. A pause of the virtual machine lets a hundred searches arrive at once, and an instant later there is room for all of them.
     * When the load is really too high, waiting does not help, and a quarter of the time is enough to find out.
     */
    private boolean place(long until) {
        try {
            return places.tryAcquire() || places.tryAcquire(Math.max(0, until - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private SearchResponse run(SearchRequest r, Query query, long start) {
        if (!place(start + deadlineNanos / 4)) { rejected.increment(); throw new Overloaded(); }
        try {
            long end = start + deadlineNanos;
            Round round = round(r, query, end);
            String searchedFor = null, didYouMean = null;
            boolean relaxed = false;
            // A guess about spelling or a wider search is made only when every shard has answered. Otherwise "nothing found" may simply be not true.
            if (round.complete()) {
                Query better = round.matched() < 3 || rare(round) ? corrected(round, end) : null;
                if (better != null && round.matched() == 0) {
                    Round second = round(r, better, end);
                    if (second.matched() > 0) { round = second; searchedFor = words(better); }
                } else if (better != null) didYouMean = words(better);
                if (round.matched() == 0 && r.mode() == QueryParser.Mode.ALL && query.must().size() > 1) {
                    Round wider = round(r, query.relaxed(), end);
                    if (wider.matched() > 0) { round = wider; relaxed = true; }
                }
            }
            ResultMerger.Merged merged = ResultMerger.merge(round.found(), r.from(), r.size());
            List<SearchResponse.Result> results = snippets(merged.page(), round.query().scored(), end, r.hedge());
            boolean partial = !round.complete() || results.size() < merged.page().size();
            return new SearchResponse(r.text(), results, round.matched(), round.exact(), partial, fanout.shards(), round.answered(), searchedFor, didYouMean, relaxed, merged.duplicates(),
                    new SearchResponse.Work(round.scored(), round.blocks(), round.hedges(), round.won()), ms(start), false);
        } finally {
            places.release();
        }
    }

    private Round round(SearchRequest r, Query q, long end) {
        CollectionStats stats = null;
        if (r.globalStats()) {
            List<CollectionStats> all = askAll(end, 0.3, r.hedge(), (leaf, ms) -> leaves.post(leaf, "/internal/stats", new Wire.StatsCall(q.scored()), CollectionStats.class, ms))
                    .stream().map(Fanout.Answer::value).toList();
            if (!all.contains(null)) stats = CollectionStats.sum(all);     // half the counts would be worse than each shard's own
        }
        CollectionStats use = stats;
        int k = (r.from() + r.size()) * 2;
        // A quarter of the time stays reserved for the second phase, which fetches titles and snippets.
        List<Fanout.Answer<Wire.SearchAnswer>> answers = askAll(end, 0.75, r.hedge(),
                (leaf, ms) -> leaves.post(leaf, "/internal/search", new Wire.SearchCall(q, k, use, ms), Wire.SearchAnswer.class, ms));
        List<ResultMerger.Found> found = new ArrayList<>();
        List<CollectionStats> counts = new ArrayList<>();
        long matched = 0, scored = 0, blocks = 0;
        boolean exact = true, complete = true;
        int answered = 0, hedges = 0, won = 0;
        for (int s = 0; s < answers.size(); s++) {
            Fanout.Answer<Wire.SearchAnswer> a = answers.get(s);
            if (a.hedged()) hedges++;
            if (a.hedgeWon()) won++;
            if (a.value() == null) { exact = complete = false; continue; }
            answered++;
            for (Hit h : a.value().hits()) found.add(new ResultMerger.Found(s, h));
            counts.add(a.value().stats());
            matched += a.value().matched(); scored += a.value().scored(); blocks += a.value().blocks();
            exact &= a.value().exact();
            complete &= a.value().complete();
        }
        if (answered == 0) throw new NothingAnswered();
        return new Round(q, found, CollectionStats.sum(counts), matched, exact && complete, complete, answered, scored, blocks, hedges, won);
    }

    private interface Sender<T> { CompletableFuture<T> send(Replica leaf, long ms); }

    private <T> List<Fanout.Answer<T>> askAll(long end, double share, boolean hedge, Sender<T> sender) {
        long wait = Math.max(1_000_000, (long) ((end - System.nanoTime()) * share));
        List<CompletableFuture<Fanout.Answer<T>>> open = new ArrayList<>();
        for (int s = 0; s < fanout.shards(); s++) open.add(fanout.ask(s, wait, hedge && hedging, replica -> sender.send(replica, wait / 1_000_000)));
        return open.stream().map(CompletableFuture::join).toList();
    }

    // ---------- spelling ----------

    private static boolean rare(Round r) { return r.query().scored().stream().anyMatch(t -> r.stats().df().getOrDefault(t, 0L) < 3); }

    /** The query with each unknown or very rare word replaced by a close one that at least a hundred times as many pages use. Null when there is none. */
    private Query corrected(Round r, long end) {
        Query q = r.query();
        for (String word : r.query().scored()) {
            long have = r.stats().df().getOrDefault(word, 0L);
            if (have >= 3 || SpellChecker.allowedEdits(word) == 0) continue;
            List<List<SpellChecker.Candidate>> found = this.<Wire.SuggestAnswer>askAll(end, 0.4, true, (leaf, ms) -> leaves.post(leaf, "/internal/suggest", new Wire.SuggestCall(word), Wire.SuggestAnswer.class, ms))
                    .stream().filter(a -> a.value() != null).map(a -> a.value().candidates()).toList();
            for (SpellChecker.Candidate c : SpellChecker.combine(found, 5))
                if (!c.term().equals(word) && c.pages() >= Math.max(3, have * 100)) { q = q.replace(word, c.term()); break; }
        }
        return q.equals(r.query()) ? null : q;
    }

    private static String words(Query q) { return String.join(" ", q.scored()); }

    // ---------- titles and snippets ----------

    /** Only for the ten pages that are shown. Making them for every candidate of every shard would be twenty times the work, thrown away. */
    private List<SearchResponse.Result> snippets(List<ResultMerger.Found> page, Set<String> terms, long end, boolean hedge) {
        Map<Integer, List<Long>> byShard = new HashMap<>();
        for (ResultMerger.Found f : page) byShard.computeIfAbsent(f.shard(), s -> new ArrayList<>()).add(f.hit().pageId());
        long wait = Math.max(1_000_000, end - System.nanoTime());
        List<CompletableFuture<Fanout.Answer<Wire.SnippetAnswer>>> open = new ArrayList<>();
        byShard.forEach((s, ids) -> open.add(fanout.ask(s, wait, hedge && hedging, r -> leaves.post(r, "/internal/snippets", new Wire.SnippetCall(ids, terms), Wire.SnippetAnswer.class, wait / 1_000_000))));
        Map<Long, Wire.Snippet> got = new HashMap<>();
        for (CompletableFuture<Fanout.Answer<Wire.SnippetAnswer>> f : open) { Fanout.Answer<Wire.SnippetAnswer> a = f.join(); if (a.value() != null) a.value().pages().forEach(p -> got.put(p.pageId(), p)); }
        List<SearchResponse.Result> out = new ArrayList<>();
        for (ResultMerger.Found f : page) {
            Wire.Snippet s = got.get(f.hit().pageId());          // missing when the page was deleted a moment ago or its shard fell silent
            if (s != null) out.add(new SearchResponse.Result(s.url(), s.site(), s.title(), s.snippet(), round(f.hit().score()), round(f.hit().text()), round(f.hit().prior()), s.crawledAt()));
        }
        return out;
    }

    // ---------- state of the cluster ----------

    public record ReplicaStatus(String address, boolean reachable, boolean avoided, Double p95Ms, Wire.Status leaf) { }

    public List<List<ReplicaStatus>> status() {
        List<List<ReplicaStatus>> out = new ArrayList<>();
        for (int s = 0; s < fanout.shards(); s++) {
            Map<Replica, CompletableFuture<Wire.Status>> asked = new java.util.LinkedHashMap<>();
            for (Replica r : fanout.replicas(s)) asked.put(r, leaves.get(r, "/internal/status", Wire.Status.class, 1000).exceptionally(e -> null));
            List<ReplicaStatus> shard = new ArrayList<>();
            asked.forEach((r, f) -> { Wire.Status st = f.join(); shard.add(new ReplicaStatus(r.address, st != null, r.isOpen(), r.p95() < 0 ? null : r.p95() / 1e6, st)); });
            out.add(shard);
        }
        return out;
    }

    private static double round(double v) { return Math.round(v * 10_000) / 10_000.0; }
    private static double ms(long start) { return Math.round((System.nanoTime() - start) / 10_000.0) / 100.0; }
}
