package com.jkbootup.cache.node;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntSupplier;

/**
 * Finds the keys that get far more requests than the rest. Only one request in sixteen is counted, which costs almost nothing; a key with
 * 500 requests per second still shows up about 31 times. Reads of a hot key tell the client so, and the client keeps it for a second.
 */
final class HotKeys {
    static final int SAMPLE = 16;

    private final int perSecond;
    private final IntSupplier dice;
    private volatile ConcurrentHashMap<String, LongAdder> counting = new ConcurrentHashMap<>();
    private volatile Map<String, Long> hot = Map.of();

    HotKeys(int perSecond) {
        this(perSecond, () -> ThreadLocalRandom.current().nextInt(SAMPLE));
    }

    HotKeys(int perSecond, IntSupplier dice) {
        this.perSecond = perSecond;
        this.dice = dice;
    }

    void record(String key) {
        if (dice.getAsInt() == 0) counting.computeIfAbsent(key, k -> new LongAdder()).increment();
    }

    boolean isHot(String key) {
        Map<String, Long> h = hot;
        return !h.isEmpty() && h.containsKey(key);
    }

    /** Called once per second: what was counted becomes the answer for the next second. */
    void rotate() {
        Map<String, LongAdder> done = counting;
        counting = new ConcurrentHashMap<>();
        Map<String, Long> next = new LinkedHashMap<>();
        done.entrySet().stream().map(e -> Map.entry(e.getKey(), e.getValue().sum() * SAMPLE)).filter(e -> e.getValue() >= perSecond)
                .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder())).limit(100).forEach(e -> next.put(e.getKey(), e.getValue()));
        hot = next;
    }

    /** Key and estimated requests in the last second, most wanted in front. */
    Map<String, Long> current() {
        return hot;
    }
}
