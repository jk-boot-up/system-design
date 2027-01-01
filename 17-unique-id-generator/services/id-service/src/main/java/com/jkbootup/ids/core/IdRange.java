package com.jkbootup.ids.core;

/** The numbers {@code from} (inclusive) to {@code to} (exclusive). */
public record IdRange(long from, long to) {
    public IdRange {
        if (from < 0 || to <= from) throw new IllegalArgumentException("empty range " + from + ".." + to);
    }

    public long size() {
        return to - from;
    }
}
