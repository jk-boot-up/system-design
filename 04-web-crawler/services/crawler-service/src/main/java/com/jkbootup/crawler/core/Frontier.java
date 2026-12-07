package com.jkbootup.crawler.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The URL frontier: what to fetch next, politely. Two ideas in one structure.
 * <ul>
 *   <li><b>Back queues, one per host.</b> A host's URLs wait in their own FIFO (breadth first within the host) and a host is
 *       handed out only when its politeness delay has passed since the last request to it, so no site is ever hit faster than
 *       its delay, however many workers there are and however many URLs of that host are queued.</li>
 *   <li><b>A ready-time heap of hosts.</b> Hosts are ordered by the instant they may be fetched from next, so {@link #next()}
 *       is O(log hosts) and never scans.</li>
 * </ul>
 * Depth is carried with each URL so a crawl can be bounded; a Bloom filter in front ({@link #offer}) drops URLs already seen.
 */
public final class Frontier {
    public record Task(String url, String host, int depth) {}

    private static final class HostQueue {
        final String host;
        final ArrayDeque<Task> urls = new ArrayDeque<>();
        Instant readyAt;
        Duration delay;
        boolean inHeap;
        boolean leased;
        HostQueue(String host, Instant readyAt, Duration delay) { this.host = host; this.readyAt = readyAt; this.delay = delay; }
    }

    private final Clock clock;
    private final BloomFilter seen;
    private final Duration defaultDelay;
    private final int maxPerHost;
    private final Map<String, HostQueue> hosts = new HashMap<>();
    private final PriorityQueue<HostQueue> ready = new PriorityQueue<>((a, b) -> a.readyAt.compareTo(b.readyAt));
    private final ReentrantLock lock = new ReentrantLock();
    private int queued;

    public Frontier(Clock clock, BloomFilter seen, Duration defaultDelay, int maxPerHost) {
        this.clock = clock;
        this.seen = seen;
        this.defaultDelay = defaultDelay;
        this.maxPerHost = maxPerHost;
    }

    /** Adds a normalised URL unless it was seen before or its host already has too many queued (a guard against crawler traps). */
    public boolean offer(String url, int depth) {
        String host = UrlNormalizer.host(url);
        lock.lock();
        try {
            HostQueue q = hosts.computeIfAbsent(host, h -> new HostQueue(h, clock.instant(), defaultDelay));
            if (q.urls.size() >= maxPerHost) return false;
            if (!seen.add(url)) return false;
            q.urls.addLast(new Task(url, host, depth));
            queued++;
            if (!q.inHeap && !q.leased) { q.inHeap = true; ready.add(q); }
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** The next URL whose host may be contacted now, or empty. The host stays leased until {@link #done}. */
    public Optional<Task> next() {
        lock.lock();
        try {
            HostQueue q = ready.peek();
            if (q == null || q.readyAt.isAfter(clock.instant())) return Optional.empty();
            ready.poll();
            q.inHeap = false;
            q.leased = true;                       // one request at a time per host
            queued--;
            return Optional.of(q.urls.pollFirst());
        } finally {
            lock.unlock();
        }
    }

    /** Releases the host; its next URL becomes available after the delay (the larger of the default and the robots Crawl-delay). */
    public void done(String host, Duration robotsDelay) {
        lock.lock();
        try {
            HostQueue q = hosts.get(host);
            if (q == null) return;
            q.leased = false;
            q.delay = robotsDelay.compareTo(defaultDelay) > 0 ? robotsDelay : defaultDelay;
            q.readyAt = clock.instant().plus(q.delay);
            if (!q.urls.isEmpty() && !q.inHeap) { q.inHeap = true; ready.add(q); }
        } finally {
            lock.unlock();
        }
    }

    public int size() {
        lock.lock();
        try { return queued; } finally { lock.unlock(); }
    }

    /** Hosts currently being fetched from. A crawl is finished when this is zero and {@link #size()} is zero. */
    public int inFlight() {
        lock.lock();
        try { return (int) hosts.values().stream().filter(h -> h.leased).count(); } finally { lock.unlock(); }
    }

    /** How long until some host becomes ready; empty if nothing is queued. */
    public Optional<Duration> untilNextReady() {
        lock.lock();
        try {
            HostQueue q = ready.peek();
            if (q == null) return Optional.empty();
            Duration d = Duration.between(clock.instant(), q.readyAt);
            return Optional.of(d.isNegative() ? Duration.ZERO : d);
        } finally {
            lock.unlock();
        }
    }
}
