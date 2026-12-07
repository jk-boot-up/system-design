package com.jkbootup.kvstore.core;

import java.util.Map;
import java.util.TreeMap;

/**
 * Per-node write counters. Compares two histories: one happened before the other, they are equal, or they are concurrent
 * (neither saw the other) -- the case a last-write-wins store silently loses data on.
 */
public record VectorClock(Map<String, Long> counters) {
    public enum Order { BEFORE, AFTER, EQUAL, CONCURRENT }

    public static final VectorClock EMPTY = new VectorClock(Map.of());

    public VectorClock {
        counters = Map.copyOf(counters);
    }

    public VectorClock increment(String node) {
        Map<String, Long> next = new TreeMap<>(counters);
        next.merge(node, 1L, Long::sum);
        return new VectorClock(next);
    }

    /** Pairwise maximum: a history that has seen both. */
    public VectorClock merge(VectorClock other) {
        Map<String, Long> next = new TreeMap<>(counters);
        other.counters.forEach((k, v) -> next.merge(k, v, Math::max));
        return new VectorClock(next);
    }

    public Order compare(VectorClock other) {
        boolean less = false, greater = false;
        for (String k : union(other)) {
            long a = counters.getOrDefault(k, 0L), b = other.counters.getOrDefault(k, 0L);
            if (a < b) less = true;
            if (a > b) greater = true;
        }
        if (less && greater) return Order.CONCURRENT;
        if (less) return Order.BEFORE;
        if (greater) return Order.AFTER;
        return Order.EQUAL;
    }

    private java.util.Set<String> union(VectorClock other) {
        java.util.Set<String> all = new java.util.TreeSet<>(counters.keySet());
        all.addAll(other.counters.keySet());
        return all;
    }

    /** "a:3,b:1" (sorted), safe to put in a header or JSON string. */
    public String encode() {
        StringBuilder sb = new StringBuilder();
        new TreeMap<>(counters).forEach((k, v) -> sb.append(sb.isEmpty() ? "" : ",").append(k).append(':').append(v));
        return sb.toString();
    }

    public static VectorClock decode(String text) {
        if (text == null || text.isBlank()) return EMPTY;
        Map<String, Long> m = new TreeMap<>();
        for (String part : text.split(",")) {
            int i = part.lastIndexOf(':');
            if (i <= 0) throw new IllegalArgumentException("bad clock: " + text);
            m.put(part.substring(0, i), Long.parseLong(part.substring(i + 1)));
        }
        return new VectorClock(m);
    }
}
