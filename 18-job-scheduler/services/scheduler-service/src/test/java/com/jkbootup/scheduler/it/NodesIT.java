package com.jkbootup.scheduler.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.scheduler.core.MisfirePolicy;
import com.jkbootup.scheduler.core.Shards;
import com.jkbootup.scheduler.node.SchedulerNode;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Whole scheduler nodes with all their threads, against one database. */
@Tag("containers")
class NodesIT extends PostgresIT {
    private static final String LATEST = "SELECT coalesce(max(extract(epoch FROM created_at - scheduled_for) * 1000), 0)::int FROM job_run";
    private static final String EARLIEST = "SELECT coalesce(min(extract(epoch FROM created_at - scheduled_for) * 1000), 0)::int FROM job_run";

    @Test
    void twoNodesShareTheShardsAndFireEveryJobOnce() {
        try (SchedulerNode a = node("a", Duration.ZERO); SchedulerNode b = node("b", Duration.ZERO)) {
            until(Duration.ofSeconds(15), () -> a.ownedShards().size() == 32 && b.ownedShards().size() == 32);
            Instant at = clock.now().plusSeconds(2);
            for (int i = 0; i < 300; i++) put(once("j" + i, at));
            until(Duration.ofSeconds(15), () -> count("SELECT count(*) FROM job_run") == 300);
            assertThat(count("SELECT count(*) FROM job_run WHERE created_at < scheduled_for - interval '50 ms'")).as("early").isZero();
        }
    }

    @Test
    void aJobCreatedForTheNextSecondIsNotLate() {
        try (SchedulerNode a = node("a", Duration.ZERO)) {
            until(Duration.ofSeconds(15), () -> a.ownedShards().size() == Shards.COUNT);
            put(once("soon", clock.now().plusMillis(400)));
            until(Duration.ofSeconds(5), () -> count("SELECT count(*) FROM job_run") == 1);
            assertThat(count(LATEST)).as("the hint arrived; the regular load alone would take up to a second").isLessThan(500);
        }
    }

    @Test
    void aNodeWithAClockTenMinutesWrongFiresOnTime() {
        for (int minutes : new int[] {-10, 10}) {
            empty();
            try (SchedulerNode a = node("a", Duration.ofMinutes(minutes))) {
                assertThat(a.clock().wallSkewMillis()).isBetween(minutes * 60_000L - 2_000, minutes * 60_000L + 2_000);
                until(Duration.ofSeconds(15), () -> a.ownedShards().size() == Shards.COUNT);
                put(cron("tick", "* * * * * *", MisfirePolicy.FIRE_ONCE, true));
                until(Duration.ofSeconds(8), () -> count("SELECT count(*) FROM job_run") >= 3);
                assertThat(count(LATEST)).isLessThan(1_000);
                assertThat(count(EARLIEST)).isGreaterThan(-50);
            }
        }
    }

    @Test
    void whenANodeDiesTheOtherTakesItsShardsAndMakesUpForTheGap() {
        SchedulerNode a = node("a", Duration.ZERO);
        try (SchedulerNode b = node("b", Duration.ZERO)) {
            until(Duration.ofSeconds(15), () -> a.ownedShards().size() == 32 && b.ownedShards().size() == 32);
            a.crash();
            Instant at = clock.now().plusMillis(500);                 // due while half of the shards have a dead owner
            for (int i = 0; i < 100; i++) put(once("j" + i, at));
            until(Duration.ofSeconds(20), () -> count("SELECT count(*) FROM job_run WHERE state = 'ACTIVE'") == 100);
            assertThat(b.ownedShards()).hasSize(Shards.COUNT);
            assertThat(count("SELECT count(*) FROM job_run")).isEqualTo(100);
        }
    }

    @Test
    void aPlannedStopHandsOverWithoutWaitingForTheLease() {
        SchedulerNode a = node("a", Duration.ZERO);
        until(Duration.ofSeconds(15), () -> a.ownedShards().size() == Shards.COUNT);
        a.close();
        assertThat(count("SELECT count(*) FROM shard_lease WHERE owner IS NOT NULL")).isZero();
        try (SchedulerNode b = node("b", Duration.ZERO)) { until(Duration.ofSeconds(2), () -> b.ownedShards().size() == Shards.COUNT); }
    }

    @Test
    void lostConnectionsHealByThemselves() {
        try (SchedulerNode a = node("a", Duration.ZERO)) {
            until(Duration.ofSeconds(15), () -> a.ownedShards().size() == Shards.COUNT);
            sql.queryForList("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE pid <> pg_backend_pid() AND datname = current_database()");
            put(once("after", clock.now().plusMillis(200)));
            until(Duration.ofSeconds(15), () -> count("SELECT count(*) FROM job_run") == 1);
        }
    }

    @Test
    void aChangedOrPausedJobDoesNotFireAtItsOldTime() throws Exception {
        try (SchedulerNode a = node("a", Duration.ZERO)) {
            until(Duration.ofSeconds(15), () -> a.ownedShards().size() == Shards.COUNT);
            put(once("moved", clock.now().plusMillis(800)));
            put(once("paused", clock.now().plusMillis(800)));
            put(once("moved", clock.now().plusSeconds(3600)));
            jobs.pause("t", "paused");
            Thread.sleep(1_500);
            assertThat(count("SELECT count(*) FROM job_run")).isZero();
        }
    }
}
