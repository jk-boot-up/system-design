package com.jkbootup.metrics.model;

import java.util.Arrays;

/** Timestamps and values of one series in time order, in two flat arrays: 16 bytes a sample and no object per sample. */
public final class Points {
    private long[] ts;
    private double[] vs;
    private int size;

    public Points() {
        this(16);
    }

    public Points(int capacity) {
        ts = new long[capacity];
        vs = new double[capacity];
    }

    public void add(long t, double v) {
        if (size == ts.length) {
            int n = Math.max(16, size * 2);
            ts = Arrays.copyOf(ts, n);
            vs = Arrays.copyOf(vs, n);
        }
        ts[size] = t;
        vs[size++] = v;
    }

    public void set(int i, double v) {
        vs[i] = v;
    }

    public int size() {
        return size;
    }

    public long time(int i) {
        return ts[i];
    }

    public double value(int i) {
        return vs[i];
    }

    /** The number of points with a timestamp at or before {@code t}. */
    public int countUpTo(long t) {
        int lo = 0, hi = size;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ts[mid] <= t) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Points p) || p.size != size) return false;
        for (int i = 0; i < size; i++)
            if (ts[i] != p.ts[i] || Double.doubleToRawLongBits(vs[i]) != Double.doubleToRawLongBits(p.vs[i])) return false;
        return true;
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(Arrays.copyOf(ts, size)) * 31 + size;
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < size; i++) b.append(i == 0 ? "" : " ").append(ts[i]).append('=').append(vs[i]);
        return b.append(']').toString();
    }
}
