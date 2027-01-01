package com.jkbootup.cache.bench;

import com.jkbootup.cache.client.CacheClient;
import com.jkbootup.cache.client.LoadingCache;
import com.jkbootup.cache.client.Protection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Load for the cluster. Every client is a virtual thread that sends its next request when the answer to the last one is here.
 *
 * <pre>
 *   LoadTest cache     directly on the cluster, through the client library; the "database" is a pause of 5 ms
 *   LoadTest hotkey    everybody wants one key, without and with the near cache
 *   LoadTest watch     like cache, but one line per second: run it and stop a node meanwhile
 *   LoadTest http      products through both catalogue services, with the real database behind them
 * </pre>
 */
public final class LoadTest {
    private static final Map<String, String> ENV = System.getenv();
    private static final int CLIENTS = number("CLIENTS", 64), SECONDS = number("SECONDS", 20), KEYS = number("KEYS", 100_000);

    private interface Call {
        void once(SplittableRandom random) throws Exception;
    }

    private LoadTest() {
    }

    public static void main(String[] args) throws Exception {
        // Java remembers for ten seconds that a name was not found. A node that comes back after a crash would stay invisible for that long.
        java.security.Security.setProperty("networkaddress.cache.ttl", "1");
        java.security.Security.setProperty("networkaddress.cache.negative.ttl", "0");
        switch (args.length == 0 ? "cache" : args[0]) {
            case "cache" -> cache();
            case "hotkey" -> hotKey();
            case "watch" -> watch();
            case "http" -> http();
            default -> throw new IllegalArgumentException("cache, hotkey, watch or http");
        }
        System.exit(0);
    }

    private static CacheClient client() {
        return new CacheClient(CacheClient.Settings.of(List.of(ENV.getOrDefault("CACHE_SEEDS", "cache-1:7000,cache-2:7000,cache-3:7000").split(",")),
                ENV.getOrDefault("CACHE_PASSWORD", "")));
    }

    private static byte[] slowLoad(String key) {
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return new byte[400];
    }

    private static void cache() throws Exception {
        try (CacheClient client = client()) {
            LoadingCache cache = new LoadingCache(client, LoadingCache.Settings.defaults());
            Zipf zipf = new Zipf(KEYS, 0.99);
            Call read = random -> cache.get("load:" + zipf.next(random), LoadTest::slowLoad, Protection.LEASED);
            System.out.printf("%d clients, %,d keys, Zipf 0.99, values of 400 bytes%n", CLIENTS, KEYS);
            run("filling", read, 10);
            long hits = cache.counters.hits.sum(), loads = cache.counters.loads.sum(), shared = cache.counters.shared.sum();
            run("reads", read, SECONDS);
            hits = cache.counters.hits.sum() - hits;
            loads = cache.counters.loads.sum() - loads;
            shared = cache.counters.shared.sum() - shared;
            System.out.printf("%-22s %.2f %% (%,d hits, %,d loads, %,d joined a request that was already on its way)%n", "hit ratio",
                    100.0 * hits / (hits + loads), hits, loads, shared);
        }
    }

    private static void hotKey() throws Exception {
        for (Protection p : List.of(Protection.NONE, Protection.FULL))
            try (CacheClient client = client()) {
                LoadingCache cache = new LoadingCache(client, LoadingCache.Settings.defaults());
                run(p == Protection.NONE ? "one key, no defence" : "one key, all defences", r -> cache.get("load:hot", LoadTest::slowLoad, p), 10);
                System.out.printf("%-22s near %,d, network %,d, loads %,d%n", "", cache.counters.near.sum() + cache.counters.shared.sum(),
                        cache.counters.hits.sum(), cache.counters.loads.sum());
            }
    }

    private static void watch() throws Exception {
        try (CacheClient client = client()) {
            LoadingCache cache = new LoadingCache(client, LoadingCache.Settings.defaults());
            Zipf zipf = new Zipf(KEYS, 0.99);
            LongAdder done = new LongAdder(), failed = new LongAdder();
            AtomicLong slowest = new AtomicLong();
            AtomicBoolean stop = new AtomicBoolean();
            for (int i = 0; i < CLIENTS; i++) {
                SplittableRandom random = new SplittableRandom(i);
                Thread.ofVirtual().start(() -> {
                    while (!stop.get()) {
                        long t = System.nanoTime();
                        try {
                            cache.get("load:" + zipf.next(random), LoadTest::slowLoad, Protection.LEASED);
                            done.increment();
                        } catch (RuntimeException e) {
                            failed.increment();
                        }
                        slowest.accumulateAndGet((System.nanoTime() - t) / 1_000_000, Math::max);
                        try {
                            Thread.sleep(2);          // a steady load that leaves room, so that the effect of the failure is what shows
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                });
            }
            System.out.printf("%6s %9s %7s %8s %8s %12s %7s %11s %s%n", "second", "answered", "failed", "hits", "loads", "from copies", "direct",
                    "slowest ms", "nodes");
            long d = 0, f = 0, h = 0, l = 0, r = 0, x = 0;
            for (int s = 1; s <= SECONDS; s++) {
                Thread.sleep(1000);
                long d2 = done.sum(), f2 = failed.sum(), h2 = cache.counters.hits.sum(), l2 = cache.counters.loads.sum(),
                        r2 = client.replicaReads.sum(), x2 = cache.counters.direct.sum();
                System.out.printf("%6d %,9d %7d %,8d %,8d %,12d %7d %11d %d%n", s, d2 - d, f2 - f, h2 - h, l2 - l, r2 - r, x2 - x,
                        slowest.getAndSet(0), client.map().nodes().size());
                d = d2;
                f = f2;
                h = h2;
                l = l2;
                r = r2;
                x = x2;
            }
            stop.set(true);
        }
    }

    private static void http() throws Exception {
        String[] targets = ENV.getOrDefault("CATALOG_URLS", "http://catalog-1:8080,http://catalog-2:8080").split(",");
        Zipf zipf = new Zipf(KEYS, 0.99);
        try (HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build()) {
            Call read = random -> {
                URI uri = URI.create(targets[random.nextInt(targets.length)] + "/api/v1/products/" + (zipf.next(random) + 1));
                var reply = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.discarding());
                if (reply.statusCode() != 200) throw new IllegalStateException("status " + reply.statusCode());
            };
            System.out.printf("%d clients, %,d products, Zipf 0.99, two services%n", CLIENTS, KEYS);
            run("warm-up", read, 30);           // both services start cold: most of the first seconds goes into compiling them
            run("GET product", read, SECONDS);
        }
    }

    private static void run(String name, Call call, int seconds) throws Exception {
        long[][] counts = new long[CLIENTS][BUCKETS];
        AtomicLong slowest = new AtomicLong();
        Thread[] threads = new Thread[CLIENTS];
        LongAdder errors = new LongAdder();
        long start = System.nanoTime(), end = start + seconds * 1_000_000_000L;
        for (int i = 0; i < CLIENTS; i++) {
            int id = i;
            SplittableRandom random = new SplittableRandom(1000 + i);
            threads[i] = Thread.ofVirtual().start(() -> {
                long[] mine = counts[id];
                long max = 0;
                for (long now = System.nanoTime(); now < end; ) {
                    try {
                        call.once(random);
                    } catch (Exception e) {
                        errors.increment();
                    }
                    long after = System.nanoTime();
                    mine[bucket(after - now)]++;
                    max = Math.max(max, after - now);
                    now = after;
                }
                slowest.accumulateAndGet(max, Math::max);
            });
        }
        for (Thread t : threads) t.join();
        long[] all = new long[BUCKETS];
        for (long[] c : counts) for (int i = 0; i < BUCKETS; i++) all[i] += c[i];
        long total = Arrays.stream(all).sum();
        double took = (System.nanoTime() - start) / 1e9;
        System.out.printf("%-22s %,9.0f requests/s   p50 %.2f ms   p95 %.2f ms   p99 %.2f ms   max %.0f ms   errors %d%n", name, total / took,
                ms(all, total, 0.50), ms(all, total, 0.95), ms(all, total, 0.99), slowest.get() / 1e6, errors.sum());
    }

    // Latencies go into buckets that are each two percent wider than the one before. A list of all of them would need more memory than the
    // container has: one hot key from the near cache gives millions of answers per second.
    private static final double WIDTH = Math.log(1.02);
    private static final int BUCKETS = 1400;

    private static int bucket(long nanos) {
        return (int) Math.min(BUCKETS - 1, Math.log(Math.max(1, nanos)) / WIDTH);
    }

    private static double ms(long[] counts, long total, double p) {
        long wanted = (long) Math.ceil(p * total), seen = 0;
        int i = 0;
        while (i < BUCKETS - 1 && (seen += counts[i]) < wanted) i++;
        return Math.exp((i + 1) * WIDTH) / 1e6;
    }

    private static int number(String name, int otherwise) {
        String v = ENV.get(name);
        return v == null || v.isBlank() ? otherwise : Integer.parseInt(v);
    }
}
