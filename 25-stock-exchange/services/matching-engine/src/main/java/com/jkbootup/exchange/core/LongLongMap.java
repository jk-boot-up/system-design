package com.jkbootup.exchange.core;

import java.util.Arrays;

/**
 * A hash table from long to long in two flat arrays, with a fixed size. {@code HashMap<Long, Long>} would create three objects for each entry.
 * Removing shifts the followers back instead of leaving a mark, so a table that lives all day never slows down. Key 0 means "empty".
 */
final class LongLongMap {
    static final long MISSING = Long.MIN_VALUE;
    private final long[] keys, values;
    private final int mask;
    private int size;

    LongLongMap(int maxEntries) {
        int slots = Integer.highestOneBit(Math.max(8, maxEntries) * 2 - 1) << 1;      // at most half full
        keys = new long[slots];
        values = new long[slots];
        mask = slots - 1;
    }

    private int home(long key) {
        return (int) (Mix.of(0, key) >>> 20) & mask;
    }

    long get(long key) {
        for (int i = home(key); ; i = (i + 1) & mask) {
            long k = keys[i];
            if (k == key) return values[i];
            if (k == 0) return MISSING;
        }
    }

    void put(long key, long value) {
        if (key == 0) throw new IllegalArgumentException("key 0");
        int i = home(key);
        while (keys[i] != 0 && keys[i] != key) i = (i + 1) & mask;
        if (keys[i] == 0) {
            if (size * 4L > keys.length * 3L) throw new IllegalStateException("table is full");
            size++;
        }
        keys[i] = key;
        values[i] = value;
    }

    void remove(long key) {
        int i = home(key);
        while (keys[i] != key) {
            if (keys[i] == 0) return;
            i = (i + 1) & mask;
        }
        size--;
        int hole = i;
        for (int j = (i + 1) & mask; keys[j] != 0; j = (j + 1) & mask) {
            // The entry at j may fill the hole only if the hole is not before its home.
            if (((j - home(keys[j])) & mask) >= ((j - hole) & mask)) {
                keys[hole] = keys[j];
                values[hole] = values[j];
                hole = j;
            }
        }
        keys[hole] = 0;
    }

    int size() {
        return size;
    }

    void clear() {
        Arrays.fill(keys, 0);
        size = 0;
    }
}
