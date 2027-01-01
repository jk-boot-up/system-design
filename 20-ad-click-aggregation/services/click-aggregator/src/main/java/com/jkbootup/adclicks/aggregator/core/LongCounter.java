package com.jkbootup.adclicks.aggregator.core;

/**
 * Counts per 64-bit key in two flat arrays (open addressing, linear probing). A {@code HashMap<Long, Integer>} needs about 50 bytes for an
 * entry and a pointer hop for each look-up; this needs 12 bytes per slot, and is kept at most 60 % full.
 */
public final class LongCounter {
    private long[] keys;
    private int[] counts;
    private int size;

    public LongCounter(int expected) {
        int capacity = Integer.highestOneBit(Math.max(8, expected * 2 - 1)) << 1;
        keys = new long[capacity];
        counts = new int[capacity];
    }

    /** Adds one and returns the new count. */
    public int increment(long key) {
        int i = slot(keys, counts, key), count = ++counts[i];
        if (count == 1) {
            keys[i] = key;
            if (++size > keys.length * 0.6) grow();
        }
        return count;
    }

    public int get(long key) {
        return counts[slot(keys, counts, key)];
    }

    public int size() {
        return size;
    }

    /** A slot is free when its count is zero, so the key zero needs no special case. */
    private static int slot(long[] keys, int[] counts, long key) {
        int mask = keys.length - 1, i = (int) Hash64.mix(key) & mask;
        while (counts[i] != 0 && keys[i] != key) i = (i + 1) & mask;
        return i;
    }

    private void grow() {
        long[] oldKeys = keys;
        int[] oldCounts = counts;
        keys = new long[oldKeys.length * 2];
        counts = new int[keys.length];
        for (int j = 0; j < oldKeys.length; j++) {
            if (oldCounts[j] == 0) continue;
            int i = slot(keys, counts, oldKeys[j]);
            keys[i] = oldKeys[j];
            counts[i] = oldCounts[j];
        }
    }
}
