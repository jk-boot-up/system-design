package com.jkbootup.cache.store;

import com.jkbootup.cache.bench.Zipf;
import java.util.SplittableRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.LongAdder;

/** Two measurements of the store alone, without a network: what the locks cost, and what one entry really takes in memory. */
public final class StoreBench {
    private StoreBench() {
    }

    public static void main(String[] args) throws Exception {
        memory();
        System.out.printf("%n%-10s %-9s %8s %14s%n", "policy", "segments", "threads", "operations/s");
        for (String policy : new String[]{"LRU", "TINY_LFU"})
            for (int segments : new int[]{1, 16})
                for (int threads : new int[]{1, 4, 8}) {
                    run(policy, segments, threads, 500);                       // warm-up
                    System.out.printf("%-10s %-9d %8d %,14.0f%n", policy, segments, threads, run(policy, segments, threads, 2000));
                }
    }

    private static double run(String policy, int segments, int threads, long millis) throws InterruptedException {
        CacheStore store = CacheStore.create(64L << 20, segments, policy);
        int keys = 200_000;
        String[] names = new String[keys];
        for (int i = 0; i < keys; i++) names[i] = "product:v1:" + i;
        byte[] value = new byte[400];
        Zipf zipf = new Zipf(keys, 0.99);
        LongAdder done = new LongAdder();
        CountDownLatch go = new CountDownLatch(1);
        Thread[] workers = new Thread[threads];
        long[] end = new long[1];
        for (int t = 0; t < threads; t++) {
            SplittableRandom random = new SplittableRandom(t);
            int[] order = new int[1 << 16];                                    // drawn before, so that the draw is not what we measure
            for (int i = 0; i < order.length; i++) order[i] = zipf.next(random);
            workers[t] = Thread.ofPlatform().start(() -> {
                try {
                    go.await();
                } catch (InterruptedException e) {
                    return;
                }
                long n = 0;
                while (System.nanoTime() < end[0])
                    for (int i = 0; i < 256; i++, n++) {
                        String key = names[order[(int) n & 0xffff]];
                        if (store.get(key) == null) store.put(key, value, 60_000);
                    }
                done.add(n);
            });
        }
        end[0] = System.nanoTime() + millis * 1_000_000;
        go.countDown();
        for (Thread w : workers) w.join();
        return done.sum() * 1000.0 / millis;
    }

    private static void memory() throws InterruptedException {
        int entries = 200_000, size = 100;
        CacheStore store = CacheStore.create(1L << 30, 16, "TINY_LFU");
        long before = used();
        for (int i = 0; i < entries; i++) store.put(new String("product:v1:" + i), new byte[size], 60_000);
        double each = (double) (used() - before) / entries;
        System.out.printf("one entry: %.0f bytes on the heap, of which key and value are %d; the store counts %d%n", each,
                size + 11 + 6, CacheStore.OVERHEAD_BYTES + size + 11 + 6);
        if (store.size() != entries) throw new IllegalStateException("entries were evicted");
    }

    private static long used() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            System.gc();
            Thread.sleep(50);
        }
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }
}
