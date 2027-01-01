package com.jkbootup.metrics.scrape;

import com.jkbootup.metrics.storage.Head;
import com.jkbootup.metrics.storage.Tsdb;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongConsumer;
import java.util.zip.GZIPInputStream;

/**
 * Pulls metrics from every target on its own schedule, one virtual thread each: a target that hangs holds up nobody else.
 */
public final class Scraper implements AutoCloseable {
    static final int MAX_BODY = 32 << 20;
    /** Bodies held in memory at the same time. A thousand targets of a megabyte must not arrive together in a small heap. */
    private static final int MAX_PARALLEL = 16;

    private record Running(Target target, Thread thread) {
    }

    private final Tsdb db;
    private final Clock clock;
    private final LongConsumer durationMs;
    private final Semaphore slots = new Semaphore(MAX_PARALLEL);
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3))
            .executor(Executors.newVirtualThreadPerTaskExecutor()).build();
    private final Map<String, Running> running = new LinkedHashMap<>();
    private volatile boolean closed;

    public Scraper(Tsdb db, Clock clock, LongConsumer durationMs) {
        this.db = db;
        this.clock = clock;
        this.durationMs = durationMs;
    }

    /** Brings the running targets in line with the list: starts new ones, ends the ones that left, keeps the rest undisturbed. */
    public synchronized void apply(List<TargetGroup> groups) {
        Map<String, Target> wanted = new LinkedHashMap<>();
        for (TargetGroup g : groups) for (String a : g.addresses()) wanted.put(g + "@" + a, new Target(g, a));
        for (var it = running.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (wanted.containsKey(e.getKey())) continue;
            e.getValue().thread.interrupt();
            it.remove();
        }
        wanted.forEach((key, t) -> running.computeIfAbsent(key, k -> new Running(t, Thread.ofVirtual().name("scrape " + t.uri).start(() -> loop(t)))));
    }

    public synchronized List<Target> targets() {
        return running.values().stream().map(Running::target).toList();
    }

    private void loop(Target t) {
        long interval = t.group.intervalMs();
        // Each target has its own place within the interval, derived from its name: load is spread, and a restart keeps the rhythm.
        long offset = Math.floorMod(t.uri.toString().hashCode() * 2654435761L, interval);
        try {
            while (!closed) {
                long now = clock.millis();
                long slot = Math.floorDiv(now - offset, interval) * interval + offset + interval;
                Thread.sleep(slot - now);
                slots.acquire();
                try {
                    scrapeOnce(t, timestamp(slot, clock.millis(), interval));
                } finally {
                    slots.release();
                }
            }
        } catch (InterruptedException removed) {
            if (!closed) goodbye(t);
        }
    }

    /**
     * A thread wakes up a millisecond or two late. Writing the planned moment instead of the real one makes the distance between samples
     * exactly constant, which the chunk encoding stores in one bit. When we are later than a hundredth of the interval, the truth
     * matters more than the bit.
     */
    static long timestamp(long planned, long actual, long interval) {
        return Math.abs(actual - planned) <= interval / 100 ? planned : actual;
    }

    void scrapeOnce(Target t, long time) {
        long start = System.nanoTime();
        Head.Batch batch = new Head.Batch();
        int samples = 0;
        String error = "";
        try {
            samples = t.fill(batch, fetch(t), time);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (Exception e) {
            // All or nothing: half a scrape would make sums over its series wrong without anybody noticing.
            batch = new Head.Batch();
            t.markAllStale(batch, time);
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
        long ms = (System.nanoTime() - start) / 1_000_000;
        durationMs.accept(ms);
        t.report(batch, "up", time, error.isEmpty() ? 1 : 0);
        t.report(batch, "scrape_duration_seconds", time, ms / 1000.0);
        t.report(batch, "scrape_samples_scraped", time, samples);
        try {
            db.append(batch);
            int refused = batch.count(Head.Outcome.SERIES_LIMIT);
            if (refused > 0) error = refused + " new series refused, the store is at its series limit";
        } catch (IOException | RuntimeException e) {
            error = "not stored: " + e.getMessage();
        }
        t.health = error.isEmpty() ? "up" : samples > 0 ? "degraded" : "down";
        t.error = error;
        t.lastScrape = time;
        t.lastDurationMs = ms;
        t.lastSamples = samples;
    }

    /** The whole exchange has one deadline; a server that sends a byte a second does not get around it. */
    private String fetch(Target t) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(t.uri).timeout(Duration.ofMillis(t.group.timeoutMs()))
                .header("Accept", "text/plain;version=0.0.4").header("Accept-Encoding", "gzip").build();
        CompletableFuture<HttpResponse<byte[]>> f = http.sendAsync(req, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_BODY));
        try {
            HttpResponse<byte[]> r = f.get(t.group.timeoutMs(), TimeUnit.MILLISECONDS);
            if (r.statusCode() != 200) throw new IOException("status " + r.statusCode());
            if (!r.headers().firstValue("Content-Encoding").orElse("").equals("gzip")) return new String(r.body(), StandardCharsets.UTF_8);
            try (InputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(r.body()))) {
                byte[] text = in.readNBytes(MAX_BODY + 1);
                if (text.length > MAX_BODY) throw new IOException("more than " + MAX_BODY + " bytes");
                return new String(text, StandardCharsets.UTF_8);
            }
        } catch (TimeoutException e) {
            f.cancel(true);
            throw new IOException("no complete answer within " + t.group.timeoutMs() + " ms");
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            throw c instanceof IOException io ? io : new IOException(c);
        }
    }

    /** The target was taken off the list: end its series now, or alerts on {@code up == 0} would fire for a machine that was retired. */
    private void goodbye(Target t) {
        Head.Batch batch = new Head.Batch();
        long now = clock.millis();
        t.markAllStale(batch, now);
        t.markReportsStale(batch, now);
        try {
            db.append(batch);
        } catch (IOException | RuntimeException e) {
            // Nothing is lost: the series simply fade out after the look-back window.
        }
    }

    public record Status(String job, String instance, String url, String health, String error, long lastScrape, long durationMs, int samples) {
    }

    public List<Status> status() {
        List<Status> out = new ArrayList<>();
        for (Target t : targets())
            out.add(new Status(t.group.job(), t.identity.get("instance"), t.uri.toString(), t.health, t.error, t.lastScrape, t.lastDurationMs, t.lastSamples));
        return out;
    }

    @Override
    public synchronized void close() {
        closed = true;
        running.values().forEach(r -> r.thread.interrupt());
        http.shutdownNow();
    }
}
