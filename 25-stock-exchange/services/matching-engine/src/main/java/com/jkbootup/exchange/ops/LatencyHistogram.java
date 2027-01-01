package com.jkbootup.exchange.ops;

import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Counts durations in buckets whose width grows with the value: 32 buckets for each doubling, so an answer is never more than about 3% off, whether it is
 * 80 nanoseconds or 8 seconds, in 15 kilobytes. An average would hide the slow orders, and the slow orders are what people complain about.
 */
public final class LatencyHistogram {
    private static final int SUB = 32;
    private final AtomicLongArray counts = new AtomicLongArray(60 * SUB);
    private volatile long max;

    static int bucket(long v) {
        if (v < SUB) return (int) Math.max(0, v);
        int exponent = 63 - Long.numberOfLeadingZeros(v);               // 5 for 32..63
        return (exponent - 4) * SUB + (int) (v >>> (exponent - 5)) - SUB;
    }

    /** The largest value that falls into the bucket. */
    static long upper(int bucket) {
        if (bucket < SUB) return bucket;
        int exponent = bucket / SUB + 4;
        return ((long) (SUB + bucket % SUB + 1) << (exponent - 5)) - 1;
    }

    public void record(long nanos) {
        counts.getAndAdd(Math.min(counts.length() - 1, bucket(nanos)), 1);
        if (nanos > max) max = nanos;                                   // two writers may lose a maximum to each other; inside the exchange each histogram has one
    }

    public long quantile(double q) {
        long n = count(), rank = Math.max(1, (long) Math.ceil(q * n)), seen = 0;
        for (int i = 0; i < counts.length(); i++) {
            if ((seen += counts.get(i)) >= rank) return Math.min(upper(i), max);
        }
        return 0;
    }

    public long count() {
        long n = 0;
        for (int i = 0; i < counts.length(); i++) n += counts.get(i);
        return n;
    }

    public long max() {
        return max;
    }

    public void reset() {
        for (int i = 0; i < counts.length(); i++) counts.set(i, 0);
        max = 0;
    }

    public String summary() {
        return "n=%d p50=%s p95=%s p99=%s p99.9=%s max=%s".formatted(count(), text(quantile(.5)), text(quantile(.95)), text(quantile(.99)), text(quantile(.999)), text(max));
    }

    public static String text(long nanos) {
        if (nanos < 10_000) return nanos + "ns";
        if (nanos < 10_000_000) return "%.1fus".formatted(nanos / 1e3);
        return "%.1fms".formatted(nanos / 1e6);
    }
}
