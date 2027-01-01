package com.jkbootup.exchange.core;

/** A small, fast hash step for digests and hash tables. Not for secrets. */
public final class Mix {
    private Mix() {}

    public static long of(long h, long value) {
        h = (h ^ value) * 0x9E3779B97F4A7C15L;
        return h ^ (h >>> 32);
    }
}
