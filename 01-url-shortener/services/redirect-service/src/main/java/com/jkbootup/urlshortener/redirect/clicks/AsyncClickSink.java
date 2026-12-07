package com.jkbootup.urlshortener.redirect.clicks;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The redirect thread only offers to a bounded in-memory queue (never blocks); one background thread drains it into the sender
 * (Kafka). A full queue or a failing sender drops the click and counts it in {@code redirect.clicks{outcome}}.
 * The event carries no IP address or other personal data: key, time, and a coarse client class.
 */
public final class AsyncClickSink implements ClickSink, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(AsyncClickSink.class);

    /** Sends one event; may block or throw (it runs on the drain thread). */
    @FunctionalInterface
    public interface Sender {
        void send(String key, String json) throws Exception;
    }

    private record Click(String key, long tsMs, String client) {}

    private final BlockingQueue<Click> queue;
    private final Sender sender;
    private final MeterRegistry metrics;
    private final Clock clock;
    private final Thread drain;
    private volatile boolean running = true;

    public AsyncClickSink(Sender sender, int capacity, MeterRegistry metrics, Clock clock) {
        this.sender = sender;
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.metrics = metrics;
        this.clock = clock;
        this.drain = Thread.ofPlatform().name("click-drain").daemon().start(this::drainLoop);
    }

    @Override
    public void record(String key, String userAgent) {
        try {
            if (!queue.offer(new Click(key, clock.millis(), classify(userAgent)))) count("dropped_queue_full");
        } catch (RuntimeException e) {
            count("dropped_error");
        }
    }

    static String classify(String ua) {
        if (ua == null || ua.isBlank()) return "other";
        String u = ua.toLowerCase(Locale.ROOT);
        return u.contains("bot") || u.contains("crawler") || u.contains("spider") ? "bot" : "browser";
    }

    static String json(Click c) {
        return "{\"key\":\"" + c.key() + "\",\"ts\":" + c.tsMs() + ",\"client\":\"" + c.client() + "\"}";   // keys are [A-Za-z0-9_-]
    }

    private void drainLoop() {
        while (running || !queue.isEmpty()) {
            try {
                Click c = queue.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (c == null) continue;
                try {
                    sender.send(c.key(), json(c));
                    count("sent");
                } catch (Exception e) {
                    count("dropped_send_failed");
                    log.debug("click dropped: {}", e.toString());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    int pending() {
        return queue.size();
    }

    @Override
    public void close() throws InterruptedException {
        running = false;
        drain.join(3000);
    }

    private void count(String outcome) {
        metrics.counter("redirect.clicks", "outcome", outcome).increment();
    }
}
