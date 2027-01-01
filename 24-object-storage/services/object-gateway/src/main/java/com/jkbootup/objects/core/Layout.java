package com.jkbootup.objects.core;

/**
 * How an object is cut. Large data goes into stripes of k data shards and m parity shards. A stripe of at most {@code smallLimit} bytes is stored as
 * full copies instead: cutting 10 KB into four pieces costs six disk writes and, for every later read, four nodes, to save 15 KB of disk.
 */
public record Layout(int k, int m, int stripeBytes, int smallLimit) {
    public Layout {
        if (stripeBytes % k != 0) throw new IllegalArgumentException("the stripe size must be a multiple of k");
        if (smallLimit >= stripeBytes) throw new IllegalArgumentException("the small limit must be below the stripe size");
    }

    public ReedSolomon codeFor(int stripeLength) { return stripeLength <= smallLimit ? new ReedSolomon(1, m) : new ReedSolomon(k, m); }

    public static int shardLength(int dataLength, int k) { return Math.ceilDiv(dataLength, k); }
}
