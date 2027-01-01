package com.jkbootup.ids.core;

import java.time.Instant;

/**
 * How 63 usable bits are shared out: 41 for milliseconds, 10 for the worker, 12 for a counter.
 *
 * <pre>
 *   0 | 41 bits: milliseconds since 2026-01-01 | 10 bits: worker | 12 bits: sequence
 * </pre>
 *
 * The sign bit stays zero, so the order of signed 64-bit numbers (Java, SQL bigint) is the order of time.
 */
public final class IdLayout {
    public static final int TIME_BITS = 41;
    public static final int WORKER_BITS = 10;
    public static final int SEQUENCE_BITS = 12;

    public static final int WORKERS = 1 << WORKER_BITS;
    public static final int SEQUENCES = 1 << SEQUENCE_BITS;
    public static final long MAX_TIME = (1L << TIME_BITS) - 1;

    /** An own epoch: with the Unix epoch, 56 of the 69 years that 41 bits can hold would already be spent. */
    public static final long EPOCH_MS = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();

    private IdLayout() {}

    public record Parts(Instant time, int worker, int sequence) {}

    /**
     * A <em>tick</em> is time and sequence glued together ({@code ms << 12 | sequence}), without the worker. Counting in ticks makes "the
     * sequence is full, go to the next millisecond" an ordinary carry of an addition.
     */
    public static long tick(long idMs, int sequence) {
        return idMs << SEQUENCE_BITS | sequence;
    }

    public static long millisOf(long tick) {
        return tick >>> SEQUENCE_BITS;
    }

    /** Opens a gap of ten bits in the tick and puts the worker into it. */
    public static long compose(long tick, int worker) {
        long ms = millisOf(tick);
        if (ms < 0 || ms > MAX_TIME) throw new IllegalArgumentException("time is outside the 41 bits: " + ms);
        if (worker < 0 || worker >= WORKERS) throw new IllegalArgumentException("worker is outside 0.." + (WORKERS - 1) + ": " + worker);
        return ms << (WORKER_BITS + SEQUENCE_BITS) | (long) worker << SEQUENCE_BITS | tick & (SEQUENCES - 1);
    }

    public static Parts parse(long id) {
        if (id < 0) throw new IllegalArgumentException("an identifier is never negative");
        long ms = id >>> (WORKER_BITS + SEQUENCE_BITS);
        return new Parts(Instant.ofEpochMilli(EPOCH_MS + ms), (int) (id >>> SEQUENCE_BITS) & (WORKERS - 1), (int) id & (SEQUENCES - 1));
    }

    /** The smallest identifier of an instant: turns "since 10:00" into a range on the primary key, without an index on a time column. */
    public static long lowestAt(Instant time) {
        long ms = time.toEpochMilli() - EPOCH_MS;
        if (ms < 0 || ms > MAX_TIME) throw new IllegalArgumentException("time is outside the range of the layout: " + time);
        return ms << (WORKER_BITS + SEQUENCE_BITS);
    }
}
