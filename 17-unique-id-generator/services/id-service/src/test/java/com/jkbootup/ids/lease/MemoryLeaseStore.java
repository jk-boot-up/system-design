package com.jkbootup.ids.lease;

import com.jkbootup.ids.core.IdClock;
import java.util.Optional;

/** The same rules as the SQL statements, with a clock that a test can move. */
public final class MemoryLeaseStore implements LeaseStore {
    final IdClock clock;
    final long[] epoch;
    final long[] until;
    public volatile boolean down;

    public MemoryLeaseStore(IdClock clock, int workers) {
        this.clock = clock;
        this.epoch = new long[workers];
        this.until = new long[workers];
    }

    @Override
    public synchronized Optional<Lease> acquire(String owner, long leaseMs) {
        check();
        long now = clock.millis();
        int best = -1;
        for (int w = 0; w < until.length; w++) if (until[w] <= now && (best < 0 || until[w] < until[best])) best = w;
        if (best < 0) return Optional.empty();
        long from = until[best];
        until[best] = now + leaseMs;
        return Optional.of(new Lease(best, ++epoch[best], from, until[best], now));
    }

    @Override
    public synchronized Optional<Renewal> renew(int worker, long e, long leaseMs) {
        check();
        if (epoch[worker] != e) return Optional.empty();
        until[worker] = Math.max(until[worker], clock.millis() + leaseMs);
        return Optional.of(new Renewal(until[worker], clock.millis()));
    }

    @Override
    public synchronized void release(int worker, long e, long lastUsedMs) {
        check();
        if (epoch[worker] != e) return;
        epoch[worker]++;
        until[worker] = Math.min(until[worker], lastUsedMs + 1);
    }

    private void check() {
        if (down) throw new IllegalStateException("connection refused");
    }
}
