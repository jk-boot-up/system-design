package com.jkbootup.exchange.core;

/**
 * Which of 65,536 prices have orders. A bit per price, a bit above for every 64 prices, a bit above for every 4,096: the best price is found with at most
 * three "find the highest bit" instructions, however many levels the book has. A tree would follow a pointer, and probably miss the cache, at
 * each of its sixteen steps.
 */
final class PriceBitmap {
    static final int SIZE = 1 << 16;
    private final long[] leaf = new long[SIZE >> 6];
    private final long[] mid = new long[SIZE >> 12];
    private long top;

    void set(int p) {
        leaf[p >> 6] |= 1L << p;
        mid[p >> 12] |= 1L << (p >> 6);
        top |= 1L << (p >> 12);
    }

    void clear(int p) {
        if ((leaf[p >> 6] &= ~(1L << p)) != 0) return;
        if ((mid[p >> 12] &= ~(1L << (p >> 6))) != 0) return;
        top &= ~(1L << (p >> 12));
    }

    /** The lowest price that is set and not below {@code from}, or −1. */
    int atOrAbove(int from) {
        if (from >= SIZE) return -1;
        if (from < 0) from = 0;
        long w = leaf[from >> 6] & (-1L << from);                       // Java shifts by the low six bits: "<< from" means "<< from % 64"
        if (w != 0) return (from & ~63) + Long.numberOfTrailingZeros(w);
        int l = (from >> 6) + 1;                                        // the next leaf word
        if (l >= leaf.length) return -1;
        w = mid[l >> 6] & (-1L << l);
        if (w == 0) {
            int m = (l >> 6) + 1;
            if (m >= mid.length) return -1;
            w = top & (-1L << m);
            if (w == 0) return -1;
            m = Long.numberOfTrailingZeros(w);
            w = mid[m];
            l = m << 6;
        }
        l = (l & ~63) + Long.numberOfTrailingZeros(w);
        return (l << 6) + Long.numberOfTrailingZeros(leaf[l]);
    }

    /** The highest price that is set and not above {@code from}, or −1. */
    int atOrBelow(int from) {
        if (from < 0) return -1;
        if (from >= SIZE) from = SIZE - 1;
        long w = leaf[from >> 6] & (-1L >>> (63 - (from & 63)));
        if (w != 0) return (from & ~63) + 63 - Long.numberOfLeadingZeros(w);
        int l = (from >> 6) - 1;
        if (l < 0) return -1;
        w = mid[l >> 6] & (-1L >>> (63 - (l & 63)));
        if (w == 0) {
            int m = (l >> 6) - 1;
            if (m < 0) return -1;
            w = top & (-1L >>> (63 - m));
            if (w == 0) return -1;
            m = 63 - Long.numberOfLeadingZeros(w);
            w = mid[m];
            l = m << 6;
        }
        l = (l & ~63) + 63 - Long.numberOfLeadingZeros(w);
        return (l << 6) + 63 - Long.numberOfLeadingZeros(leaf[l]);
    }
}
