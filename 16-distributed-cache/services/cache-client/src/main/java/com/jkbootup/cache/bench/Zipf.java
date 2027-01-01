package com.jkbootup.cache.bench;

import java.util.Arrays;
import java.util.random.RandomGenerator;

/**
 * Draws numbers so that rank r is asked for in proportion to 1 / r^s: a few keys get most requests, as in real shops and feeds.
 * Rank 0 is the most popular. A table of cumulative shares and a binary search: exact, and quick enough for a load generator.
 */
public final class Zipf {
    private final double[] cumulative;

    public Zipf(int n, double s) {
        cumulative = new double[n];
        double sum = 0;
        for (int i = 0; i < n; i++) cumulative[i] = sum += 1 / Math.pow(i + 1, s);
        for (int i = 0; i < n; i++) cumulative[i] /= sum;
    }

    public int next(RandomGenerator random) {
        int i = Arrays.binarySearch(cumulative, random.nextDouble());
        return Math.min(i < 0 ? -i - 1 : i, cumulative.length - 1);
    }

    /** The share of all requests that the most popular k keys get: the best a cache of k entries could do on this trace in the long run. */
    public double shareOfTop(int k) {
        return cumulative[Math.min(k, cumulative.length) - 1];
    }
}
