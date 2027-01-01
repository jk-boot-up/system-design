package com.jkbootup.queue.admin;

import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;

/** Counts durations in buckets that grow with the value: 32 steps for every doubling, so a percentile is at most about 3 % too high. Lock-free. */
public final class LatencyHistogram {
    private static final int STEPS = 32, STEP_BITS = 5;

    private final AtomicLongArray buckets = new AtomicLongArray(60 * STEPS);
    private final LongAdder count = new LongAdder(), sum = new LongAdder();

    public void record(long nanos) {
        long v = Math.max(1, nanos);
        buckets.incrementAndGet(bucket(v));
        count.increment();
        sum.add(v);
    }

    private static int bucket(long v) {
        if (v < STEPS) return (int) v;
        int shift = 63 - Long.numberOfLeadingZeros(v) - STEP_BITS;
        return (shift + 1) * STEPS + (int) (v >>> shift) - STEPS;
    }

    /** The largest value that falls into the bucket. */
    private static long upper(int bucket) {
        if (bucket < STEPS) return bucket;
        int shift = bucket / STEPS - 1;
        return ((long) (bucket % STEPS + STEPS + 1) << shift) - 1;
    }

    public long count() { return count.sum(); }

    public double sumSeconds() { return sum.sum() / 1e9; }

    /** @param q between 0 and 1 */
    public long quantileNanos(double q) {
        long total = 0;
        for (int i = 0; i < buckets.length(); i++) total += buckets.get(i);
        long rank = Math.max(1, (long) Math.ceil(total * q)), seen = 0;
        for (int i = 0; i < buckets.length(); i++) if ((seen += buckets.get(i)) >= rank && total > 0) return upper(i);
        return 0;
    }

    public long atMost(long nanos) {
        long seen = 0;
        for (int i = 0; i < buckets.length() && upper(i) <= nanos; i++) seen += buckets.get(i);
        return seen;
    }
}
