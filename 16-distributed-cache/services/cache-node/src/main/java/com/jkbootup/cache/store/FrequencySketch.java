package com.jkbootup.cache.store;

/**
 * Counts how often keys were asked for, in four bits each, without storing the keys: a count-min sketch. A key has one counter in each
 * of four rows, and its estimate is the smallest of the four, because collisions can only make a counter too large.
 *
 * <p>Fifteen is the highest count, and that is enough: the sketch only has to say which of two keys is more popular. When it has seen
 * ten times as many requests as it has counters per row, all counters are halved, so yesterday's favourite does not stay for ever.
 */
final class FrequencySketch {
    private static final long HALVE_MASK = 0x7777777777777777L;
    private static final long[] SEEDS = {0xc3a5c85c97cb3127L, 0xb492b66fbe98f273L, 0x9ae16a3b2f90404fL, 0xcbf29ce484222325L};

    private final long[] table;             // 16 counters of 4 bits in each long; row r uses 4 of them
    private final int mask;
    private final int sampleSize;
    private int samples;

    FrequencySketch(int expectedEntries) {
        int width = Integer.highestOneBit(Math.max(16, expectedEntries) * 2 - 1);
        table = new long[width];
        mask = width - 1;
        sampleSize = width * 10;
    }

    int estimate(long hash) {
        int min = 15;
        for (int row = 0; row < 4; row++) {
            long h = spread(hash, row);
            min = Math.min(min, (int) (table[(int) h & mask] >>> shift(h, row)) & 15);
        }
        return min;
    }

    void increment(long hash) {
        boolean grew = false;
        for (int row = 0; row < 4; row++) {
            long h = spread(hash, row);
            int i = (int) h & mask, s = shift(h, row);
            if (((table[i] >>> s) & 15) < 15) {
                table[i] += 1L << s;
                grew = true;
            }
        }
        if (grew && ++samples == sampleSize) halve();
    }

    private void halve() {
        for (int i = 0; i < table.length; i++) table[i] = (table[i] >>> 1) & HALVE_MASK;
        samples /= 2;
    }

    /** Each row must place a key independently of the others, or two keys that collide once would collide everywhere. */
    private static long spread(long hash, int row) {
        long h = (hash + SEEDS[row]) * SEEDS[row];
        return h ^ (h >>> 32);
    }

    /** Row r owns the counters 4r to 4r+3 of a long; two more bits of the hash choose one of them. */
    private static int shift(long h, int row) {
        return (row * 4 + (int) (h >>> 60 & 3)) * 4;
    }

    int bytes() {
        return table.length * 8;
    }
}
