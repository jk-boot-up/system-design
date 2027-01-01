package com.jkbootup.auction.store;

import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The database's clock, so that every node of the service agrees on the time.
 *
 * <p>It is a statement of its own on purpose. {@code SELECT clock_timestamp(), ... FOR UPDATE} looks cheaper, but PostgreSQL
 * works out the selected values before it waits for the lock: after a wait of a second the time would be a second old, and a late
 * bid would count as being in time. {@code now()} is worse still: it is the time when the transaction began.
 */
public final class DatabaseClock implements TimeSource {
    private final JdbcClient jdbc;

    public DatabaseClock(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override public Instant now() {
        return jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single().toInstant();
    }
}
