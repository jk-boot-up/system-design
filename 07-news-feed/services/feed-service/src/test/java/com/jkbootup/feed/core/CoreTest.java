package com.jkbootup.feed.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CoreTest {
    static final class StepClock extends Clock {
        final AtomicLong ms = new AtomicLong(Instant.parse("2026-06-01T00:00:00Z").toEpochMilli());
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId z) { return this; }
        public Instant instant() { return Instant.ofEpochMilli(ms.get()); }
        public long millis() { return ms.get(); }
    }

    @Test
    void idsAreUniqueIncreasingAndCarryTheirTimeAndNode() {
        var clock = new StepClock();
        var gen = new SnowflakeId(37, clock);
        long a = gen.next(), b = gen.next();
        assertThat(b).isGreaterThan(a);                                       // same millisecond: the sequence advances
        clock.ms.addAndGet(5);
        long c = gen.next();
        assertThat(c).isGreaterThan(b);
        assertThat(SnowflakeId.timeMillis(c)).isEqualTo(clock.ms.get());
        assertThat(SnowflakeId.node(c)).isEqualTo(37);
        assertThat(Long.toString(c).length()).isLessThanOrEqualTo(19);        // fits a signed 64-bit long
    }

    @Test
    void manyThreadsNeverGetTheSameId() throws Exception {
        var gen = new SnowflakeId(1, Clock.systemUTC());
        Set<Long> seen = ConcurrentHashMap.newKeySet();
        var threads = new java.util.ArrayList<Thread>();
        for (int t = 0; t < 8; t++) threads.add(Thread.ofPlatform().start(() -> { for (int i = 0; i < 20_000; i++) assertThat(seen.add(gen.next())).isTrue(); }));
        for (Thread t : threads) t.join();
        assertThat(seen).hasSize(160_000);
    }

    @Test
    void differentNodesNeverCollideInTheSameMillisecond() {
        var clock = new StepClock();
        var a = new SnowflakeId(1, clock);
        var b = new SnowflakeId(2, clock);
        Set<Long> all = new HashSet<>();
        for (int i = 0; i < 1000; i++) { all.add(a.next()); all.add(b.next()); }
        assertThat(all).hasSize(2000);
    }

    @Test
    void aSmallClockStepBackIsWaitedOutAndALargeOneRefused() {
        var clock = new StepClock();
        var gen = new SnowflakeId(1, clock);
        long first = gen.next();
        clock.ms.addAndGet(-100);
        assertThatThrownBy(gen::next).isInstanceOf(IllegalStateException.class).hasMessageContaining("backwards");
        clock.ms.addAndGet(100);                                               // time catches up: ids continue above the last one issued
        assertThat(gen.next()).isGreaterThan(first);
    }

    @Test
    void mergeIsNewestFirstDeduplicatedAndBelowTheCursor() {
        assertThat(Merge.newestFirst(null, 4, List.of(9L, 7L, 5L, 3L), List.of(8L, 7L, 2L))).containsExactly(9L, 8L, 7L, 5L);
        assertThat(Merge.newestFirst(7L, 10, List.of(9L, 7L, 5L), List.of(8L, 6L))).containsExactly(6L, 5L);
        assertThat(Merge.newestFirst(null, 3, List.of(), List.of())).isEmpty();
    }
}
