package com.jkbootup.cache.store;

import com.jkbootup.cache.bench.Zipf;
import com.jkbootup.cache.ring.Hashing;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.SplittableRandom;

/**
 * Plays the same traces through every eviction policy and prints the hit ratios, next to the best that is possible at all: an oracle
 * that knows the future and always throws out the key that is needed last. Seeds are fixed, so everybody gets the same numbers.
 */
public final class EvictionBench {
    static final int KEYS = 100_000, REQUESTS = 1_000_000;

    private EvictionBench() {
    }

    public static void main(String[] args) {
        Map<String, int[]> traces = new java.util.LinkedHashMap<>();
        traces.put("steady popularity (Zipf 0.99)", steady(0.99));
        traces.put("flatter popularity (Zipf 0.80)", steady(0.80));
        traces.put("steady plus scans", withScans());
        traces.put("popularity that shifts", shifting());
        System.out.printf("%,d keys, %,d requests per trace, the last 80 %% measured%n", KEYS, REQUESTS);
        traces.forEach((name, trace) -> {
            System.out.printf("%n%s%n%-12s %8s %8s %8s %8s %8s%n", name, "cache size", "FIFO", "LRU", "SIEVE", "TINY_LFU", "oracle");
            for (int size : new int[]{1_000, 5_000, 10_000}) {
                System.out.printf("%-12s", String.format("%,d", size));
                for (EvictionPolicy.Kind kind : EvictionPolicy.Kind.values()) System.out.printf(" %7.2f%%", 100 * hitRatio(trace, kind, size));
                System.out.printf(" %7.2f%%%n", 100 * oracle(trace, size));
            }
        });
    }

    static int[] steady(double skew) {
        Zipf zipf = new Zipf(KEYS, skew);
        SplittableRandom random = new SplittableRandom(42);
        int[] trace = new int[REQUESTS];
        for (int i = 0; i < REQUESTS; i++) trace[i] = zipf.next(random);
        return trace;
    }

    /** Every 100,000 requests a report reads 20,000 keys, each once, that nobody else ever asks for. */
    static int[] withScans() {
        int[] trace = steady(0.99);
        int next = KEYS;
        for (int start = 50_000; start < REQUESTS; start += 100_000)
            for (int i = 0; i < 20_000; i++) trace[start + i] = next++;
        return trace;
    }

    /** Every 100,000 requests the popular keys are other ones: the ranking moves on by 2,000 places. */
    static int[] shifting() {
        int[] trace = steady(0.99);
        for (int i = 0; i < REQUESTS; i++) trace[i] = (trace[i] + i / 100_000 * 2_000) % KEYS;
        return trace;
    }

    static double hitRatio(int[] trace, EvictionPolicy.Kind kind, int size) {
        Segment segment = new Segment(kind.create(size, size), () -> 0, new StoreStats());
        byte[] value = new byte[0];
        int from = trace.length / 5, hits = 0;
        long version = 0;
        for (int i = 0; i < trace.length; i++) {
            String key = "k" + trace[i];
            if (segment.read(key) != null) {
                if (i >= from) hits++;
            } else {
                segment.write(key, Hashing.hash64(key), value, 0, ++version, 1);
            }
        }
        return (double) hits / (trace.length - from);
    }

    static double oracle(int[] trace, int size) {
        int[] nextUse = new int[trace.length];
        Map<Integer, Integer> seen = new HashMap<>();
        for (int i = trace.length - 1; i >= 0; i--) {
            Integer later = seen.put(trace[i], i);
            nextUse[i] = later == null ? Integer.MAX_VALUE : later;
        }
        int[] due = new int[Arrays.stream(trace).max().orElseThrow() + 1];       // key -> its next use, or -1 when it is not cached
        Arrays.fill(due, -1);
        PriorityQueue<long[]> latest = new PriorityQueue<>((a, b) -> Long.compare(b[0], a[0]));
        int cached = 0, hits = 0, from = trace.length / 5;
        for (int i = 0; i < trace.length; i++) {
            int key = trace[i];
            if (due[key] >= 0) {
                if (i >= from) hits++;
            } else {
                cached++;
            }
            due[key] = nextUse[i];
            latest.add(new long[]{nextUse[i], key});
            while (cached > size) {
                long[] e = latest.poll();
                if (due[(int) e[1]] == e[0]) {                                   // otherwise the queue entry is outdated
                    due[(int) e[1]] = -1;
                    cached--;
                }
            }
        }
        return (double) hits / (trace.length - from);
    }
}
