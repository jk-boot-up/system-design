package com.jkbootup.feed.core;

import java.time.Clock;
import java.time.Instant;

/**
 * 64-bit time-ordered ids without coordination: 41 bits of milliseconds since 2026-01-01 | 10 bits node | 12 bits sequence (4,096 ids per
 * millisecond per node). Ids sort by creation time, so "newer than" is a numeric comparison and a feed needs no separate timestamp index.
 * If the clock moves backwards the generator waits (up to 5 ms) rather than issue an id smaller than one it already issued.
 */
public final class SnowflakeId {
    public static final long EPOCH_MS = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
    private static final int NODE_BITS = 10, SEQ_BITS = 12;
    private static final long SEQ_MASK = (1L << SEQ_BITS) - 1;

    private final long node;
    private final Clock clock;
    private long lastMs = -1;
    private long seq;

    public SnowflakeId(int node, Clock clock) {
        if (node < 0 || node >= (1 << NODE_BITS)) throw new IllegalArgumentException("node must be 0..1023");
        this.node = node;
        this.clock = clock;
    }

    public synchronized long next() {
        long now = clock.millis() - EPOCH_MS;
        if (now < lastMs) {
            if (lastMs - now > 5) throw new IllegalStateException("clock moved backwards by " + (lastMs - now) + " ms");
            now = waitUntil(lastMs);
        }
        if (now == lastMs) {
            seq = (seq + 1) & SEQ_MASK;
            if (seq == 0) now = waitUntil(lastMs + 1);          // 4,096 ids used up in this millisecond
        } else {
            seq = 0;
        }
        lastMs = now;
        return (now << (NODE_BITS + SEQ_BITS)) | (node << SEQ_BITS) | seq;
    }

    private long waitUntil(long ms) {
        long now;
        while ((now = clock.millis() - EPOCH_MS) < ms) Thread.onSpinWait();
        return now;
    }

    public static long timeMillis(long id) { return (id >>> (NODE_BITS + SEQ_BITS)) + EPOCH_MS; }

    public static int node(long id) { return (int) ((id >>> SEQ_BITS) & ((1 << NODE_BITS) - 1)); }
}
