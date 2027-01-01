package com.jkbootup.scheduler.store;

import com.jkbootup.scheduler.core.TimeSource;
import java.time.Clock;
import java.util.function.LongSupplier;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The database's time, without asking the database each time.
 *
 * <p>Each sync measures "database time minus this process's monotonic timer" and takes the sample with the shortest round trip, because the answer was
 * written somewhere inside that round trip: the error is at most half of it. Between syncs the monotonic timer counts on. The wall clock of this
 * computer is only compared, never used, so a wrong or jumping clock cannot fire a job early or late.
 */
public class DbClock implements TimeSource {
    private static final int SAMPLES = 5;

    private final LongSupplier dbMicros;
    private final LongSupplier nanoTime;
    private final Clock wall;
    private volatile long offsetNanos;
    private volatile long errorNanos = Long.MAX_VALUE;
    private volatile long wallSkewMillis;

    public DbClock(JdbcClient db, Clock wall) {
        this(() -> db.sql("SELECT (extract(epoch FROM clock_timestamp()) * 1000000)::bigint").query(Long.class).single(), System::nanoTime, wall);
    }

    DbClock(LongSupplier dbMicros, LongSupplier nanoTime, Clock wall) {
        this.dbMicros = dbMicros;
        this.nanoTime = nanoTime;
        this.wall = wall;
    }

    public void sync() {
        long best = Long.MAX_VALUE, offset = 0;
        for (int i = 0; i < SAMPLES; i++) {
            long before = nanoTime.getAsLong();
            long db = dbMicros.getAsLong() * 1000;
            long trip = nanoTime.getAsLong() - before;
            if (trip < best) { best = trip; offset = db - (before + trip / 2); }
        }
        offsetNanos = offset;
        errorNanos = best / 2;
        wallSkewMillis = wall.millis() - millis();
    }

    @Override public long millis() { return Math.floorDiv(nanoTime.getAsLong() + offsetNanos, 1_000_000L); }

    /** How far this computer's own clock is from the database's. For the operator; nothing in the scheduler reads it. */
    public long wallSkewMillis() { return wallSkewMillis; }

    public double errorMillis() { return errorNanos / 1e6; }
}
