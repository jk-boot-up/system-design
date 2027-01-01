package com.jkbootup.search.core.text;

import java.util.Collection;

/**
 * A 64-bit fingerprint in which similar texts differ in few bits. Every pair of neighbouring words votes on all 64 bits; a small edit changes few votes,
 * so few bits flip. Used to show only one of several near-identical pages.
 */
public final class SimHash {
    /** Up to this many different bits count as "the same page again". */
    public static final int NEAR = 3;

    private SimHash() { }

    public static long of(Collection<Token> tokens) {
        int[] votes = new int[64];
        long previous = 0;
        for (Token t : tokens) {
            long word = hash(t.term());
            long h = mix(previous * 31 + word);
            previous = word;
            for (int b = 0; b < 64; b++) votes[b] += (h >>> b & 1) == 1 ? 1 : -1;
        }
        long out = 0;
        for (int b = 0; b < 64; b++) if (votes[b] > 0) out |= 1L << b;
        return out;
    }

    public static boolean near(long a, long b) { return Long.bitCount(a ^ b) <= NEAR; }

    /** 64-bit string hash (FNV-1a, then a final mix so that low bits are good enough for "modulo shards"). */
    public static long hash(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; }
        return mix(h);
    }

    static long mix(long z) {
        z = (z ^ z >>> 30) * 0xbf58476d1ce4e5b9L;
        z = (z ^ z >>> 27) * 0x94d049bb133111ebL;
        return z ^ z >>> 31;
    }
}
