package com.jkbootup.locks.cli;

import java.util.Arrays;

/** Exact percentiles: keeps every duration. A load test of a minute fits easily. */
final class Histogram {
    private long[] nanos = new long[1024];
    private int size;

    synchronized void add(long n) {
        if (size == nanos.length) nanos = Arrays.copyOf(nanos, size * 2);
        nanos[size++] = n;
    }

    synchronized int count() {
        return size;
    }

    /** The smallest duration that at least {@code p} percent of all durations do not exceed, in milliseconds. */
    synchronized double percentile(double p) {
        if (size == 0) return Double.NaN;
        long[] sorted = Arrays.copyOf(nanos, size);
        Arrays.sort(sorted);
        return sorted[Math.max(0, (int) Math.ceil(p / 100 * size) - 1)] / 1e6;
    }

    double max() {
        return percentile(100);
    }
}
