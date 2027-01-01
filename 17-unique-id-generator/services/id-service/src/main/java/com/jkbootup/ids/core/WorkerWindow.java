package com.jkbootup.ids.core;

import com.jkbootup.ids.core.IdRefusedException.Reason;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The right to use one worker number for identifiers whose time lies in {@code [from, until)}, and the position inside that window.
 *
 * <p>The window is a reservation of <em>identifier time</em>, written to the database before it is used. The next holder of the same worker number
 * starts where this one ends. So two holders can never produce the same identifier, whatever their clocks say and however long one of them was
 * paused: a check of the wall clock ("is my lease still valid?") would leave a gap between the check and the use; this has none.
 *
 * <p>The whole mutable position is one number, the last tick given out. Every identifier is one successful compare-and-set on it.
 */
public final class WorkerWindow {
    private static final long SEALED = Long.MAX_VALUE;

    private final int worker;
    private final long epoch;
    private final long from;
    private volatile long until;
    private final AtomicLong lastTick;

    /**
     * @param epoch grows with every new holder of the worker number
     * @param from  Unix milliseconds, inclusive
     * @param until Unix milliseconds, exclusive
     * @param after no identifier of this window has a time at or before this one (the last use by the same process under another number)
     */
    public WorkerWindow(int worker, long epoch, long from, long until, long after) {
        this.worker = worker;
        this.epoch = epoch;
        this.from = from;
        this.until = until;
        long start = Math.max(0, Math.max(from, after + 1) - IdLayout.EPOCH_MS);
        this.lastTick = new AtomicLong(IdLayout.tick(start, 0) - 1);
    }

    /**
     * Takes {@code count} consecutive ticks and returns the first.
     *
     * @param driftMs how far identifier time may run ahead of the clock; it absorbs both a small step back and a burst of more than 4096 a millisecond
     */
    long take(int count, IdClock clock, long driftMs) {
        while (true) {
            // First the tick, then the clock. The other way round, a thread that is held up between the two would compare a fresh tick with an old
            // time, and would blame a healthy clock for being behind.
            long last = lastTick.get();
            long now = clock.millis() - IdLayout.EPOCH_MS;
            if (last == SEALED) throw new IdRefusedException(Reason.NO_WORKER, 100, "the worker number was given back");
            // Time never goes back: either the clock is ahead of the last identifier, or counting simply goes on after it.
            long first = Math.max(last + 1, now < 0 ? 0 : IdLayout.tick(now, spread(now)));
            long end = first + count - 1;
            long endMs = IdLayout.millisOf(end);
            long ahead = endMs - now;
            if (ahead > driftMs)
                throw new IdRefusedException(Reason.CLOCK_BEHIND, ahead - driftMs, "the clock is " + ahead + " ms behind the last identifier");
            // 'until' only grows while the window is open, so a stale read refuses too early but never too late.
            if (endMs + IdLayout.EPOCH_MS >= until)
                throw new IdRefusedException(Reason.WINDOW_ENDED, 1000, "worker " + worker + " has no reserved time left");
            if (lastTick.compareAndSet(last, end)) return first;
        }
    }

    /**
     * Where the sequence starts in a fresh millisecond: 0 to 63 instead of always 0. At a low rate every identifier would otherwise end in twelve
     * zero bits, and "id modulo number of shards" would send all rows to one shard.
     */
    static int spread(long idMs) {
        return (int) (idMs * 0x9E3779B97F4A7C15L >>> 58);
    }

    /** The database has confirmed a later end. */
    public void extendTo(long newUntil) {
        if (newUntil > until) until = newUntil;     // one caller only: the lease keeper
    }

    /**
     * Ends the window for good and returns the time (Unix milliseconds) of the last identifier, or {@code from - 1} if there was none. A thread that is in
     * the middle of {@link #take} loses its compare-and-set, so after this call the answer cannot become outdated.
     */
    public long seal() {
        long last = lastTick.getAndSet(SEALED);
        if (last == SEALED) throw new IllegalStateException("already sealed");
        return Math.max(from - 1, last < 0 ? 0 : IdLayout.millisOf(last) + IdLayout.EPOCH_MS);
    }

    public int worker() {
        return worker;
    }

    public long epoch() {
        return epoch;
    }

    public long from() {
        return from;
    }

    public long until() {
        return until;
    }
}
