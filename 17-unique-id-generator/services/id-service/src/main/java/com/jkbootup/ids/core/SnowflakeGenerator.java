package com.jkbootup.ids.core;

import com.jkbootup.ids.core.IdRefusedException.Reason;
import java.util.concurrent.locks.LockSupport;

/** 64-bit, time-ordered identifiers. Safe for many threads, without a lock; strictly growing within one process. */
public final class SnowflakeGenerator {
    /** Ids {@code compose(firstTick + i, worker)} for i below count. The ticks are consecutive; the ids are too, except where a millisecond ends. */
    public record Batch(long firstTick, int worker, int count) {
        public long id(int i) {
            return IdLayout.compose(firstTick + i, worker);
        }

        public long[] toArray() {
            long[] ids = new long[count];
            for (int i = 0; i < count; i++) ids[i] = id(i);
            return ids;
        }
    }

    private final IdClock clock;
    private final long driftMs;
    private final long maxWaitMs;
    private volatile WorkerWindow window;

    /**
     * @param driftMs   how far identifier time may be ahead of the clock
     * @param maxWaitMs when the drift budget is used up, wait at most this long for the clock before refusing
     */
    public SnowflakeGenerator(IdClock clock, long driftMs, long maxWaitMs) {
        this.clock = clock;
        this.driftMs = driftMs;
        this.maxWaitMs = maxWaitMs;
    }

    public void open(WorkerWindow w) {
        window = w;
    }

    /** Stops the generator; returns the sealed window's last used time, or -1 if it was not open. */
    public long close() {
        WorkerWindow w = window;
        window = null;
        return w == null ? -1 : w.seal();
    }

    public WorkerWindow window() {
        return window;
    }

    public long next() {
        Batch b = next(1);
        return b.id(0);
    }

    public Batch next(int count) {
        if (count < 1) throw new IllegalArgumentException("count must be positive");
        long waited = 0;
        while (true) {
            try {
                return tryNext(count);
            } catch (IdRefusedException e) {
                // A short wait repairs a small step back or a very large burst. A long one would only hide a broken clock and pile up callers.
                if (e.reason() != Reason.CLOCK_BEHIND || waited + e.retryAfterMs() > maxWaitMs) throw e;
                waited += e.retryAfterMs();
                LockSupport.parkNanos(e.retryAfterMs() * 1_000_000);
                if (Thread.currentThread().isInterrupted()) throw e;
            }
        }
    }

    /** Like {@link #next(int)} but never waits. */
    public Batch tryNext(int count) {
        WorkerWindow w = window;
        if (w == null) throw new IdRefusedException(Reason.NO_WORKER, 1000, "no worker number is reserved yet");
        return new Batch(w.take(count, clock, driftMs), w.worker(), count);
    }
}
