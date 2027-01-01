package com.jkbootup.scheduler.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.scheduler.core.MisfirePolicy;
import com.jkbootup.scheduler.core.Shards;
import com.jkbootup.scheduler.store.FireStore;
import com.jkbootup.scheduler.store.JobStore;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("containers")
class FiringIT extends PostgresIT {
    @Test
    void aDueJobBecomesOneRunAndMovesOn() {
        JobStore.Job j = put(cron("tick", "* * * * * *", MisfirePolicy.FIRE_ONCE, true));
        until(Duration.ofSeconds(3), () -> clock.now().isAfter(j.nextFireAt()));
        var r = fire.fire("n", own("n"), List.of(j.id()));
        assertThat(r.runs()).isEqualTo(1);
        assertThat(r.next().get(j.id())).hasValueSatisfying(n -> assertThat(n).isAfter(j.nextFireAt()));
        assertThat(jobs.runs(j.id(), 10)).singleElement().satisfies(x -> assertThat(x.scheduledFor()).isEqualTo(j.nextFireAt()));
    }

    @Test
    void aJobThatIsNotDueYetComesBackWithItsTime() {
        JobStore.Job j = put(once("later", clock.now().plusSeconds(60)));
        var r = fire.fire("n", own("n"), List.of(j.id()));
        assertThat(r.runs()).isZero();
        assertThat(r.next().get(j.id())).contains(jobs.find("t", "later", false).orElseThrow().nextFireAt());
    }

    /** Twelve threads believe they own the same shards and fire the same 200 jobs at the same moment. */
    @Test
    void firingTheSameJobsAtOnceMakesOneRunEach() {
        List<UUID> ids = IntStream.range(0, 200).mapToObj(i -> put(once("j" + i, clock.now().minusMillis(10))).id()).toList();
        Map<Integer, Long> epochs = own("n");
        CompletableFuture.allOf(IntStream.range(0, 12).mapToObj(i -> CompletableFuture.runAsync(() -> fire.fire("n", epochs, ids), Thread.ofVirtual()::start)).toArray(CompletableFuture[]::new)).join();
        assertThat(count("SELECT count(*) FROM job_run")).isEqualTo(200);
        assertThat(count("SELECT count(*) FROM task_run")).isEqualTo(200);
        assertThat(count("SELECT count(*) FROM job WHERE state = 'DONE'")).isEqualTo(200);
    }

    @Test
    void anOwnerFromBeforeCannotFire() {
        JobStore.Job j = put(once("x", clock.now().minusMillis(10)));
        Map<Integer, Long> old = own("frozen");
        sql.update("UPDATE shard_lease SET lease_until = now() - interval '1 second'");
        Map<Integer, Long> now = own("successor");
        var refused = fire.fire("frozen", old, List.of(j.id()));
        assertThat(refused.runs()).isZero();
        assertThat(refused.lostShards()).containsExactly(j.shard());
        assertThat(now.get(j.shard())).isEqualTo(old.get(j.shard()) + 1);
        assertThat(fire.fire("successor", now, List.of(j.id())).runs()).isEqualTo(1);
    }

    @Test
    void theUniqueKeyIsTheLastGuard() {
        JobStore.Job j = put(once("x", clock.now().minusMillis(10)));
        Map<Integer, Long> epochs = own("n");
        fire.fire("n", epochs, List.of(j.id()));
        sql.update("UPDATE job SET next_fire_at = run_at, state = 'ACTIVE'");              // as if the job row had been restored from an old copy
        assertThat(fire.fire("n", epochs, List.of(j.id())).runs()).isZero();
        assertThat(count("SELECT count(*) FROM task_run")).isEqualTo(1);
    }

    @Test
    void missedTimesFollowThePolicyAndSkipsAreVisible() {
        // The jobs fire half an hour away from now, so the number of missed times cannot change while the test runs. Times are worked out in UTC here:
        // date_trunc in the database would use the zone of the session, and in a zone such as India's its full hours are not those of the job.
        Instant last = clock.now().truncatedTo(ChronoUnit.MINUTES).minus(Duration.ofMinutes(30));
        for (MisfirePolicy p : MisfirePolicy.values()) put(cron(p.name(), last.atOffset(ZoneOffset.UTC).getMinute() + " * * * *", p, true));
        sql.update("UPDATE job SET next_fire_at = ?", last.minus(Duration.ofHours(4)).atOffset(ZoneOffset.UTC));
        sql.update("UPDATE job SET misfire_grace_ms = 100");
        List<UUID> ids = sql.queryForList("SELECT id FROM job", UUID.class);
        fire.fire("n", own("n"), ids);
        String q = "SELECT count(*) FROM job_run r JOIN job j ON j.id = r.job_id WHERE j.name = ? AND r.state = ?";
        assertThat(count(q, "FIRE_ONCE", "ACTIVE")).isEqualTo(1);
        assertThat(count(q, "FIRE_ALL", "ACTIVE")).isEqualTo(5);
        assertThat(count(q, "SKIP", "ACTIVE")).isZero();
        assertThat(count(q, "SKIP", "SKIPPED")).isEqualTo(1);
        assertThat(sql.queryForObject("SELECT reason FROM job_run r JOIN job j ON j.id = r.job_id WHERE j.name = 'SKIP'", String.class)).isEqualTo("missed 5 fire time(s), policy SKIP");
    }

    @Test
    void withoutOverlapARunIsSkippedWhileTheOneBeforeIsActive() {
        JobStore.Job j = put(cron("tick", "* * * * * *", MisfirePolicy.FIRE_ONCE, false));
        Map<Integer, Long> epochs = own("n");
        for (int i = 0; i < 2; i++) {
            until(Duration.ofSeconds(3), () -> clock.now().isAfter(jobs.find("t", "tick", false).orElseThrow().nextFireAt()));
            fire.fire("n", epochs, List.of(j.id()));
        }
        assertThat(jobs.runs(j.id(), 10)).extracting(JobStore.Run::state).containsExactlyInAnyOrder("ACTIVE", "SKIPPED");
        assertThat(fire.trigger(j, "by-hand").created()).isTrue();
        assertThat(count("SELECT count(*) FROM job_run WHERE state = 'SKIPPED'")).isEqualTo(2);
    }

    @Test
    void aRequestedRunStartsOncePerKey() {
        JobStore.Job j = put(once("x", clock.now().plusSeconds(3600)));
        var made = new ArrayList<CompletableFuture<FireStore.Triggered>>();
        for (int i = 0; i < 10; i++) made.add(CompletableFuture.supplyAsync(() -> fire.trigger(j, "button")));
        assertThat(made.stream().map(CompletableFuture::join).filter(FireStore.Triggered::created)).hasSize(1);
        assertThat(count("SELECT count(*) FROM job_run")).isEqualTo(1);
    }

    @Test
    void sendingADefinitionAgainKeepsItsPlace() {
        JobStore.Job a = put(cron("c", "*/5 * * * *", MisfirePolicy.FIRE_ONCE, true));
        sql.update("UPDATE job SET next_fire_at = next_fire_at - interval '1 day'");
        JobStore.Job b = put(cron("c", "*/5 * * * *", MisfirePolicy.SKIP, true));
        assertThat(b.id()).isEqualTo(a.id());
        assertThat(b.nextFireAt()).as("a waiting fire time is not lost").isEqualTo(a.nextFireAt().minus(Duration.ofDays(1)));
        assertThat(put(cron("c", "*/7 * * * *", MisfirePolicy.SKIP, true)).nextFireAt()).isAfter(clock.now());
    }

    @Test
    void sharesAreTakenOnceAndGivenBack() {
        assertThat(shards.acquire("a", Duration.ofSeconds(30), 40)).hasSize(40);
        assertThat(shards.acquire("b", Duration.ofSeconds(30), 40)).hasSize(24);
        shards.release("a", List.of(0, 1));
        assertThat(shards.acquire("b", Duration.ofSeconds(30), 40)).containsOnlyKeys(0, 1).containsValue(2L);
        shards.leave("b");
        assertThat(shards.acquire("a", Duration.ofSeconds(30), Shards.COUNT)).hasSize(26);
    }
}
