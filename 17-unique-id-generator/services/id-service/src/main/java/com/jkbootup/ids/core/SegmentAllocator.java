package com.jkbootup.ids.core;

import com.jkbootup.ids.core.IdRefusedException.Reason;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Small, dense numbers from ranges that the database gives out. Two ranges are kept: one in use, and the next, fetched while a fifth of the first is
 * still left, so a caller normally never waits for the database.
 *
 * <p>The size of a range follows the demand. A range should last about {@code targetMs}: long enough to live through a short database outage, short
 * enough that a restart does not throw a great many numbers away.
 */
public final class SegmentAllocator {
    private static final class Segment {
        final IdRange range;
        final AtomicLong next;
        final long openedMs;

        Segment(IdRange range, long openedMs) {
            this.range = range;
            this.next = new AtomicLong(range.from());
            this.openedMs = openedMs;
        }
    }

    private final String tag;
    private final RangeSource source;
    private final Executor executor;
    private final IdClock clock;
    private final long minStep;
    private final long maxStep;
    private final long targetMs;
    private final long waitMs;

    private volatile Segment current;
    private volatile CompletableFuture<IdRange> spare;      // guarded by this for writes
    private volatile long step;

    public SegmentAllocator(String tag, RangeSource source, Executor executor, IdClock clock, long minStep, long maxStep, long targetMs, long waitMs) {
        this.tag = tag;
        this.source = source;
        this.executor = executor;
        this.clock = clock;
        this.minStep = minStep;
        this.maxStep = maxStep;
        this.targetMs = targetMs;
        this.waitMs = waitMs;
        this.step = minStep;
    }

    public long next() {
        while (true) {
            Segment s = current;
            if (s != null) {
                long v = s.next.getAndIncrement();
                if (v < s.range.to()) {
                    if (spare == null && s.range.to() - v <= s.range.size() / 5) fetchSpare();
                    return v;
                }
            }
            advance(s);
        }
    }

    public long[] next(int count) {
        long[] ids = new long[count];
        for (int i = 0; i < count; i++) ids[i] = next();
        return ids;
    }

    private synchronized void fetchSpare() {
        if (spare == null) spare = CompletableFuture.supplyAsync(() -> source.reserve(tag, step), executor);
    }

    /** Puts the spare range into use. Callers queue on the monitor; the one that enters first does the work for all. */
    private synchronized void advance(Segment seen) {
        if (current != seen) return;
        fetchSpare();
        IdRange range;
        try {
            range = spare.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IdRefusedException(Reason.NO_RANGE, 1000, "interrupted while waiting for a range of " + tag);
        } catch (java.util.concurrent.TimeoutException e) {
            // The request stays: its range is used by a later caller and is not lost.
            throw new IdRefusedException(Reason.NO_RANGE, 1000, "the database has not answered with a range of " + tag);
        } catch (java.util.concurrent.ExecutionException e) {
            spare = null;                                   // the next caller asks again
            if (e.getCause() instanceof UnknownTagException u) throw u;
            throw new IdRefusedException(Reason.NO_RANGE, 1000, "no new range of " + tag + ": " + e.getCause().getMessage());
        }
        long now = clock.millis();
        if (seen != null) {
            long lasted = now - seen.openedMs;
            if (lasted < targetMs / 2) step = Math.min(maxStep, step * 2);
            else if (lasted > targetMs * 2) step = Math.max(minStep, step / 2);
        }
        current = new Segment(range, now);
        spare = null;
    }

    /** Numbers that can still be given out without the database. */
    public long remaining() {
        Segment s = current;
        CompletableFuture<IdRange> f = spare;
        long inUse = s == null ? 0 : Math.max(0, s.range.to() - s.next.get());
        return inUse + (f != null && f.isDone() && !f.isCompletedExceptionally() ? f.join().size() : 0);
    }

    public long step() {
        return step;
    }

    /** The tag must be created by an operator first, so a typing mistake cannot start a new, overlapping number series. */
    public static final class UnknownTagException extends RuntimeException {
        public UnknownTagException(String tag) {
            super("no number series is called '" + tag + "'");
        }
    }
}
