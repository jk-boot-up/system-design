package com.jkbootup.crawler;

import com.jkbootup.crawler.core.BloomFilter;
import com.jkbootup.crawler.core.Frontier;
import com.jkbootup.crawler.core.LinkExtractor;
import com.jkbootup.crawler.core.UrlNormalizer;
import com.jkbootup.crawler.fetch.Fetcher;
import com.jkbootup.crawler.fetch.RobotsCache;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Runs crawls. One crawl = one {@link Frontier} (so one Bloom filter) plus worker threads that loop: take a ready URL, check
 * robots.txt, fetch, extract links, offer the new ones, release the host. A crawl stops when the frontier is empty and nothing is in
 * flight, or the page limit is reached, or it is cancelled.
 */
@Service
public class CrawlEngine {
    private static final Logger log = LoggerFactory.getLogger(CrawlEngine.class);

    public enum State { RUNNING, COMPLETED, STOPPED }

    public record PageRecord(String url, int depth, int status, String title, int links, String contentHash, String duplicateOf) {}

    public static class ApiException extends RuntimeException {
        public final int status;
        public final String code;
        public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    }

    public static final class Crawl {
        public final String id = UUID.randomUUID().toString();
        public final Instant startedAt;
        public final List<String> seeds;
        public final int maxPages, maxDepth;
        public final boolean sameHostOnly;
        public volatile State state = State.RUNNING;
        public final List<PageRecord> pages = Collections.synchronizedList(new ArrayList<>());
        public final Map<String, AtomicInteger> skipped = new ConcurrentHashMap<>();
        final Frontier frontier;
        final Set<String> allowedHosts;
        final Map<String, String> contentSeen = new ConcurrentHashMap<>();
        final AtomicInteger fetched = new AtomicInteger();
        volatile boolean cancelled;

        Crawl(Instant at, List<String> seeds, int maxPages, int maxDepth, boolean sameHostOnly, Set<String> allowedHosts, Frontier frontier) {
            this.startedAt = at; this.seeds = seeds; this.maxPages = maxPages; this.maxDepth = maxDepth;
            this.sameHostOnly = sameHostOnly; this.allowedHosts = allowedHosts; this.frontier = frontier;
        }

        public int queued() { return frontier.size(); }

        void skip(String reason) { skipped.computeIfAbsent(reason, k -> new AtomicInteger()).incrementAndGet(); }
    }

    private final Map<String, Crawl> crawls = new ConcurrentHashMap<>();
    private final Fetcher fetcher;
    private final RobotsCache robots;
    private final CrawlerProperties props;
    private final Clock clock;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicInteger running = new AtomicInteger();

    public CrawlEngine(Fetcher fetcher, RobotsCache robots, CrawlerProperties props, Clock clock) {
        this.fetcher = fetcher;
        this.robots = robots;
        this.props = props;
        this.clock = clock;
    }

    public Crawl start(List<String> seedUrls, Integer maxPages, Integer maxDepth, Boolean sameHostOnly) {
        if (seedUrls == null || seedUrls.isEmpty() || seedUrls.size() > 100) throw new ApiException(400, "INVALID_SEEDS", "give between 1 and 100 seed URLs");
        int pages = maxPages == null ? 100 : maxPages, depth = maxDepth == null ? 3 : maxDepth;
        if (pages < 1 || pages > props.maxPagesLimit()) throw new ApiException(400, "INVALID_MAX_PAGES", "maxPages must be 1.." + props.maxPagesLimit());
        if (depth < 0 || depth > props.maxDepthLimit()) throw new ApiException(400, "INVALID_MAX_DEPTH", "maxDepth must be 0.." + props.maxDepthLimit());
        List<String> seeds = new ArrayList<>();
        for (String s : seedUrls) seeds.add(UrlNormalizer.normalize(s).orElseThrow(() -> new ApiException(400, "INVALID_SEEDS", "not an http(s) URL: " + s)));
        for (String s : seeds) if (!fetcher.guard().isAllowed(s)) throw new ApiException(400, "SEED_NOT_ALLOWED", "this address cannot be crawled: " + s);
        if (running.incrementAndGet() > props.maxConcurrentCrawls()) {
            running.decrementAndGet();
            throw new ApiException(429, "TOO_MANY_CRAWLS", "the maximum number of concurrent crawls is running");
        }
        boolean same = sameHostOnly == null || sameHostOnly;
        var frontier = new Frontier(clock, new BloomFilter(Math.max(1000, pages * 20L), 0.001), props.politenessDelay(), props.maxQueuedPerHost());
        var crawl = new Crawl(clock.instant(), seeds, pages, depth, same, seeds.stream().map(UrlNormalizer::host).collect(Collectors.toSet()), frontier);
        crawls.put(crawl.id, crawl);
        seeds.forEach(s -> frontier.offer(s, 0));
        for (int i = 0; i < props.workers(); i++) executor.submit(() -> worker(crawl));
        return crawl;
    }

    public Crawl get(String id) {
        Crawl c = crawls.get(id);
        if (c == null) throw new ApiException(404, "CRAWL_NOT_FOUND", "no such crawl");
        return c;
    }

    public void stop(String id) {
        get(id).cancelled = true;
    }

    private void worker(Crawl c) {
        try {
            while (!c.cancelled && c.state == State.RUNNING) {
                if (c.fetched.get() >= c.maxPages) { finish(c, State.COMPLETED); return; }
                var task = c.frontier.next();
                if (task.isEmpty()) {
                    if (c.frontier.size() == 0 && c.frontier.inFlight() == 0) { finish(c, State.COMPLETED); return; }
                    Duration wait = c.frontier.untilNextReady().orElse(Duration.ofMillis(20));
                    Thread.sleep(Math.max(5, Math.min(wait.toMillis(), 100)));
                    continue;
                }
                Duration robotsDelay = Duration.ZERO;
                try {
                    robotsDelay = process(c, task.get());
                } catch (RuntimeException e) {
                    log.warn("processing {} failed", task.get().url(), e);
                    c.skip("error");
                } finally {
                    c.frontier.done(task.get().host(), robotsDelay);
                }
            }
            if (c.cancelled) finish(c, State.STOPPED);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized void finish(Crawl c, State s) {
        if (c.state == State.RUNNING) {
            c.state = s;
            running.decrementAndGet();
        }
    }

    /** @return the robots Crawl-delay of the host, so the frontier can space the next request */
    private Duration process(Crawl c, Frontier.Task t) {
        URI u = URI.create(t.url());
        String origin = u.getScheme() + "://" + u.getRawAuthority();
        var rules = robots.rulesFor(origin);
        String pathAndQuery = u.getRawPath() + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
        if (!rules.isAllowed(pathAndQuery)) { c.skip("robots"); return rules.crawlDelay(); }
        if (c.fetched.incrementAndGet() > c.maxPages) { c.fetched.decrementAndGet(); return rules.crawlDelay(); }

        var r = fetcher.fetch(t.url());
        if (r.outcome() != Fetcher.Outcome.OK) {
            c.fetched.decrementAndGet();
            c.skip(r.outcome().name().toLowerCase());
            return rules.crawlDelay();
        }
        var page = LinkExtractor.extract(r.finalUrl(), r.body());
        String hash = sha256(r.body());
        String dup = c.contentSeen.putIfAbsent(hash, t.url());
        if (dup == null && t.depth() < c.maxDepth) {
            for (String link : page.links()) {
                if (c.sameHostOnly && !c.allowedHosts.contains(UrlNormalizer.host(link))) continue;
                c.frontier.offer(link, t.depth() + 1);
            }
        }
        c.pages.add(new PageRecord(t.url(), t.depth(), r.status(), page.title(), page.links().size(), hash, dup));
        return rules.crawlDelay();
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
