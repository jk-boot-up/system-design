package com.jkbootup.ids.lease;

import com.jkbootup.ids.core.IdClock;
import com.jkbootup.ids.core.SnowflakeGenerator;
import com.jkbootup.ids.core.WorkerWindow;
import com.jkbootup.ids.lease.LeaseStore.Lease;
import com.jkbootup.ids.lease.LeaseStore.Renewal;
import java.util.Optional;

/**
 * Keeps the generator supplied with reserved identifier time. {@link #tick()} is called every few seconds.
 *
 * <p>Nothing here has to be on time. If a tick comes late, or never, the generator reaches the end of its window and refuses; it cannot go beyond.
 */
public final class LeaseKeeper {
    public enum Outcome { ACQUIRED, RENEWED, LOST_AND_REPLACED, NONE_FREE }

    private final LeaseStore store;
    private final SnowflakeGenerator generator;
    private final IdClock clock;
    private final String owner;
    private final long leaseMs;

    private long lastUsed = -1;                 // across all windows of this process, so its identifiers keep growing after a change of number
    private volatile long clockOffsetMs;

    public LeaseKeeper(LeaseStore store, SnowflakeGenerator generator, IdClock clock, String owner, long leaseMs) {
        this.store = store;
        this.generator = generator;
        this.clock = clock;
        this.owner = owner;
        this.leaseMs = leaseMs;
    }

    /** @throws RuntimeException if the store cannot be reached; the current window stays in use */
    public synchronized Outcome tick() {
        WorkerWindow w = generator.window();
        if (w == null) return acquire() ? Outcome.ACQUIRED : Outcome.NONE_FREE;
        Optional<Renewal> r = store.renew(w.worker(), w.epoch(), leaseMs);
        if (r.isPresent()) {
            w.extendTo(r.get().until());
            clockOffsetMs = clock.millis() - r.get().storeNow();
            return Outcome.RENEWED;
        }
        // Somebody else has the number. What we gave out is still ours: it lies before the beginning of the new holder's window.
        lastUsed = Math.max(lastUsed, generator.close());
        return acquire() ? Outcome.LOST_AND_REPLACED : Outcome.NONE_FREE;
    }

    private boolean acquire() {
        Optional<Lease> lease = store.acquire(owner, leaseMs);
        if (lease.isEmpty()) return false;
        Lease l = lease.get();
        clockOffsetMs = clock.millis() - l.storeNow();
        generator.open(new WorkerWindow(l.worker(), l.epoch(), l.from(), l.until(), lastUsed));
        return true;
    }

    /** Seals the generator first and tells the store after, never the other way round. */
    public synchronized void stop() {
        WorkerWindow w = generator.window();
        if (w == null) return;
        lastUsed = generator.close();
        store.release(w.worker(), w.epoch(), lastUsed);
    }

    /** Clock of this node minus clock of the store at the last contact; includes up to one round trip. */
    public long clockOffsetMs() {
        return clockOffsetMs;
    }
}
