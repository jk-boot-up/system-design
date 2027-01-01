package com.jkbootup.search.core.index;

/** A fixed set of page numbers as bits. Null stands for "empty", which most segments are. */
public final class Bits {
    private Bits() { }

    public static boolean get(long[] bits, int i) { return bits != null && (bits[i >> 6] >>> i & 1) == 1; }

    /** Returns a changed copy: searches that hold the old array keep seeing the old state. */
    static long[] with(long[] bits, int i, int size) {
        long[] copy = bits == null ? new long[(size + 63) >> 6] : bits.clone();
        copy[i >> 6] |= 1L << i;
        return copy;
    }

    static int count(long[] bits) {
        int n = 0;
        if (bits != null) for (long b : bits) n += Long.bitCount(b);
        return n;
    }
}
