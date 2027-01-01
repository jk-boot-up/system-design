package com.jkbootup.scheduler.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Random;
import org.junit.jupiter.api.Test;

class DbClockTest {
    /** True time moves by hand; each question to the database takes a random time each way. */
    private long nanos = 5_000_000_000L;
    private static final long DB_EPOCH = 1_800_000_000_000L;
    private final Random r = new Random(1);

    private long db(int maxWayMillis) {
        nanos += r.nextLong(maxWayMillis * 1_000_000L);
        long answer = DB_EPOCH * 1_000 + nanos / 1_000;
        nanos += r.nextLong(maxWayMillis * 1_000_000L);
        return answer;
    }

    @Test
    void theErrorIsAtMostHalfARoundTrip() {
        DbClock c = new DbClock(() -> db(40), () -> nanos, Clock.systemUTC());
        for (int i = 0; i < 200; i++) {
            c.sync();
            assertThat(Math.abs(c.millis() - (DB_EPOCH + nanos / 1_000_000))).isLessThanOrEqualTo((long) c.errorMillis() + 1);
            nanos += 1_000_000_000L;
        }
    }

    @Test
    void aWrongWallClockIsReportedAndChangesNothing() {
        Clock tenMinutesAhead = Clock.fixed(Instant.ofEpochMilli(DB_EPOCH + 5_000 + 600_000), ZoneOffset.UTC);
        DbClock c = new DbClock(() -> db(1), () -> nanos, tenMinutesAhead);
        c.sync();
        assertThat(c.wallSkewMillis()).isBetween(599_900L, 600_100L);
        assertThat(c.millis()).isBetween(DB_EPOCH + 5_000, DB_EPOCH + 5_020);
        nanos += 60_000_000_000L;
        assertThat(c.millis()).isBetween(DB_EPOCH + 65_000, DB_EPOCH + 65_020);
    }
}
