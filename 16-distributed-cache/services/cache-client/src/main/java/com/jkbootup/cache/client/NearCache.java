package com.jkbootup.cache.client;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * A few hot values inside the application for a very short time. One key lives on one node, so a key that everybody wants is limited by
 * that node however many nodes there are; a copy in every application process takes that load away. Because no message removes the
 * copies in other processes, the time to live is the longest time a reader can see an old value here. Keep it at about a second.
 */
public final class NearCache<V> {
    private record Slot<V>(V value, long until) {
    }

    private final Map<String, Slot<V>> slots;
    private final long ttlMillis;
    private final LongSupplier clock;

    public NearCache(int maxEntries, long ttlMillis, LongSupplier millis) {
        this.ttlMillis = ttlMillis;
        this.clock = millis;
        this.slots = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Slot<V>> eldest) {
                return size() > maxEntries;
            }
        };
    }

    public synchronized V get(String key) {
        Slot<V> s = slots.get(key);
        if (s == null) return null;
        if (s.until > clock.getAsLong()) return s.value;
        slots.remove(key);
        return null;
    }

    public synchronized void put(String key, V value) {
        slots.put(key, new Slot<>(value, clock.getAsLong() + ttlMillis));
    }

    public synchronized void remove(String key) {
        slots.remove(key);
    }

    public synchronized int size() {
        return slots.size();
    }
}
