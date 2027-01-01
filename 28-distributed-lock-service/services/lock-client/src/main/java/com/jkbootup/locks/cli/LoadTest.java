package com.jkbootup.locks.cli;

import com.jkbootup.locks.client.Grant;
import com.jkbootup.locks.client.LockClient;
import com.jkbootup.locks.client.LockException;
import com.jkbootup.locks.client.LockSession;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** About a minute of load in phases, each with a fixed number of clients that send the next request when the last one is answered. */
final class LoadTest {
    interface Step {
        void run(int client, int turn) throws Exception;
    }

    private LoadTest() { }

    static void run(Map<String, String> o) throws Exception {
        LockClient client = Worker.client();
        long seconds = Long.parseLong(o.getOrDefault("seconds", "8"));
        if (o.getOrDefault("phase", "all").equals("failover")) {
            failover(client, Long.parseLong(o.getOrDefault("seconds", "20")));
            return;
        }
        List<LockSession> sessions = new ArrayList<>();
        for (int i = 0; i < 128; i++) sessions.add(client.openSession("load-" + i, Duration.ofSeconds(30)));

        System.out.println("| Phase | Clients | Operations per second | p50 ms | p95 ms | p99 ms | max ms | Errors |");
        System.out.println("|---|---:|---:|---:|---:|---:|---:|---:|");
        Step pair = (c, turn) -> {
            Grant g = sessions.get(c).acquire("load/own-" + c, Duration.ZERO).orElseThrow();
            sessions.get(c).release(g);
        };
        phase("warm-up, not counted", 32, 5, 2, pair);
        for (int clients : new int[] {1, 16, 64, 128}) phase("own lock: acquire and release", clients, seconds, 2, pair);

        AtomicInteger inside = new AtomicInteger();
        AtomicInteger together = new AtomicInteger();
        AtomicLong newest = new AtomicLong();
        phase("one lock for all: wait, acquire, release", 32, seconds, 2, (c, turn) -> {
            Grant g = sessions.get(c).acquire("load/shared", Duration.ofSeconds(30)).orElseThrow();
            if (inside.incrementAndGet() != 1 || newest.getAndSet(g.token()) >= g.token()) together.incrementAndGet();
            inside.decrementAndGet();
            sessions.get(c).release(g);
        });
        System.out.println("| check: holders at the same time or tokens out of order | | " + together.get() + " | | | | | |");
        phase("read, linearizable", 64, seconds, 1, (c, turn) -> client.look("load/own-" + c));
        phase("warm-up of the followers, not counted", 64, 5, 1, (c, turn) -> client.lookLocally("load/own-" + c));
        phase("read, any node, may be old", 64, seconds, 1, (c, turn) -> client.lookLocally("load/own-" + c));
        sessions.forEach(LockSession::close);
    }

    static void phase(String name, int clients, long seconds, int operationsPerStep, Step step) throws InterruptedException {
        Histogram h = new Histogram();
        AtomicInteger errors = new AtomicInteger();
        AtomicBoolean stop = new AtomicBoolean();
        List<Thread> threads = new ArrayList<>();
        long start = System.nanoTime();
        for (int i = 0; i < clients; i++) {
            int c = i;
            threads.add(Thread.ofVirtual().start(() -> {
                for (int turn = 0; !stop.get(); turn++) {
                    long t = System.nanoTime();
                    try {
                        step.run(c, turn);
                        h.add(System.nanoTime() - t);
                    } catch (Exception e) {
                        errors.incrementAndGet();
                    }
                }
            }));
        }
        Thread.sleep(seconds * 1000);
        stop.set(true);
        for (Thread t : threads) t.join();
        double took = (System.nanoTime() - start) / 1e9;
        System.out.printf("| %s | %d | %.0f | %.1f | %.1f | %.1f | %.1f | %d |%n", name, clients, h.count() * operationsPerStep / took,
                h.percentile(50), h.percentile(95), h.percentile(99), h.max(), errors.get());
    }

    /** One client takes and releases a lock without pause while somebody stops the leader; the longest gap is what users notice. */
    private static void failover(LockClient client, long seconds) {
        try (LockSession s = client.openSession("failover", Duration.ofSeconds(10))) {
            long end = System.nanoTime() + seconds * 1_000_000_000L;
            long last = System.nanoTime();
            long longest = 0;
            int done = 0;
            long token = 0;
            System.out.println("started");
            while (System.nanoTime() < end) {
                try {
                    Grant g = s.acquire("load/failover", Duration.ZERO).orElseThrow();
                    if (g.token() <= token) throw new IllegalStateException("token " + g.token() + " after " + token);
                    token = g.token();
                    s.release(g);
                } catch (LockException e) {
                    System.out.println("error: " + e.getMessage());
                    continue;
                }
                long now = System.nanoTime();
                longest = Math.max(longest, now - last);
                last = now;
                done++;
            }
            System.out.printf("%d pairs of acquire and release, longest gap %d ms, session still alive: %s%n", done, longest / 1_000_000, s.isAlive());
        }
    }
}
