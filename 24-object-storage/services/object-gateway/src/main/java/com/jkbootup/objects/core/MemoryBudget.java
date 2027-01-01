package com.jkbootup.objects.core;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Bytes that requests may hold in buffers at one time. A gateway with a heap of 129 MB and a budget of 48 MB can carry eight full stripes; the next request waits a moment and is
 * then told to slow down. Refusing one request is better than an out-of-memory error, which ends all of them.
 */
public final class MemoryBudget {
    private static final int UNIT = 64 << 10;
    private final Semaphore units;
    private final int total;
    private final Duration patience;

    public static final class Exhausted extends RuntimeException { Exhausted() { super("the gateway is busy; try again"); } }

    public interface Lease extends AutoCloseable {
        /** Gives back what is no longer needed and keeps {@code bytes}. */
        void shrinkTo(long bytes);

        @Override void close();
    }

    public MemoryBudget(long bytes, Duration patience) {
        total = Math.toIntExact(bytes / UNIT);
        units = new Semaphore(total, true);
        this.patience = patience;
    }

    public Lease acquire(long bytes) {
        int n = (int) Math.min(total, Math.max(1, Math.ceilDiv(bytes, UNIT)));
        try {
            if (!units.tryAcquire(n, patience.toMillis(), TimeUnit.MILLISECONDS)) throw new Exhausted();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Exhausted();
        }
        var held = new java.util.concurrent.atomic.AtomicInteger(n);
        return new Lease() {
            @Override public void shrinkTo(long keep) { giveBack((int) Math.min(total, Math.ceilDiv(keep, UNIT))); }
            @Override public void close() { giveBack(0); }

            private void giveBack(int keep) {
                int before = held.getAndUpdate(h -> Math.min(h, keep));
                if (before > keep) units.release(before - keep);
            }
        };
    }

    public long free() { return (long) units.availablePermits() * UNIT; }
}
