package com.jkbootup.crawler.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * A thread-safe Bloom filter for "have we seen this URL?". No false negatives; false positives at the configured rate, which for a
 * crawler means a few pages are never fetched, an acceptable loss for a fixed, small memory footprint (about 1.2 bytes per URL at 1 %).
 * Two 64-bit hashes from one SHA-256 are combined (Kirsch-Mitzenmacher) to produce k indexes.
 */
public final class BloomFilter {
    private final AtomicLongArray bits;
    private final long sizeBits;
    private final int hashes;

    public BloomFilter(long expectedInsertions, double falsePositiveRate) {
        if (expectedInsertions < 1 || falsePositiveRate <= 0 || falsePositiveRate >= 1) throw new IllegalArgumentException("bad parameters");
        this.sizeBits = Math.max(64, (long) Math.ceil(-expectedInsertions * Math.log(falsePositiveRate) / (Math.log(2) * Math.log(2))));
        this.hashes = Math.max(1, (int) Math.round((double) sizeBits / expectedInsertions * Math.log(2)));
        this.bits = new AtomicLongArray((int) ((sizeBits + 63) / 64));
    }

    /** @return true if the element was new (definitely not seen before); false if it was probably seen */
    public boolean add(String element) {
        long[] h = hash(element);
        boolean changed = false;
        for (int i = 0; i < hashes; i++) {
            long idx = Math.floorMod(h[0] + i * h[1], sizeBits);
            changed |= setBit(idx);
        }
        return changed;
    }

    public boolean mightContain(String element) {
        long[] h = hash(element);
        for (int i = 0; i < hashes; i++) {
            long idx = Math.floorMod(h[0] + i * h[1], sizeBits);
            if ((bits.get((int) (idx >>> 6)) & (1L << (idx & 63))) == 0) return false;
        }
        return true;
    }

    public long sizeBytes() { return sizeBits / 8; }

    public int hashFunctions() { return hashes; }

    private boolean setBit(long idx) {
        int word = (int) (idx >>> 6);
        long mask = 1L << (idx & 63);
        while (true) {
            long old = bits.get(word);
            if ((old & mask) != 0) return false;
            if (bits.compareAndSet(word, old, old | mask)) return true;
        }
    }

    private static long[] hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            long a = 0, b = 0;
            for (int i = 0; i < 8; i++) { a = (a << 8) | (d[i] & 0xff); b = (b << 8) | (d[8 + i] & 0xff); }
            return new long[] {a, b | 1};
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
