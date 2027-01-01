package com.jkbootup.scheduler.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.scheduler.core.AttemptEnd;
import com.jkbootup.scheduler.store.JobStore;
import com.jkbootup.scheduler.store.TaskStore.Claimed;
import com.jkbootup.scheduler.store.TaskStore.EndResult;
import com.jkbootup.scheduler.store.TaskStore.Held;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("containers")
class QueueIT extends PostgresIT {
    private static final Duration LEASE = Duration.ofSeconds(30);

    private UUID start(String name, com.jkbootup.scheduler.store.JobSpec.TaskSpec... t) { return fire.trigger(put(once(name, clock.now().plusSeconds(3600), t)), "k").runId(); }
    private List<Claimed> claim(int max) { return tasks.claim("w", List.of("noop"), max, LEASE); }
    private Map<String, String> states(UUID run) { return jobs.tasks(run).stream().collect(Collectors.toMap(JobStore.Task::key, JobStore.Task::state)); }
    private String runState(UUID run) { return jobs.run("t", run).orElseThrow().state(); }
    private void expire() { sql.update("UPDATE task_run SET lease_until = now() - interval '1 second' WHERE state = 'RUNNING'"); }

    @Test
    void manyWorkersNeverGetTheSameTask() {
        for (int i = 0; i < 300; i++) start("j" + i);
        var got = new ConcurrentLinkedQueue<Claimed>();
        CompletableFuture.allOf(IntStream.range(0, 16).mapToObj(w -> CompletableFuture.runAsync(() -> {
            for (List<Claimed> c; !(c = claim(7)).isEmpty(); ) got.addAll(c);
        }, Thread.ofVirtual()::start)).toArray(CompletableFuture[]::new)).join();
        assertThat(got).hasSize(300);
        assertThat(got.stream().map(Claimed::taskId).collect(Collectors.toSet())).hasSize(300);
        assertThat(got.stream().map(Claimed::fencingToken).collect(Collectors.toSet())).hasSize(300);
    }

    @Test
    void urgentTasksGoFirstAndUnknownHandlersStay() {
        start("normal");
        start("urgent");
        start("foreign");
        sql.update("UPDATE task_run SET priority = 1 WHERE job_name = 'urgent'");
        sql.update("UPDATE task_run SET handler = 'other' WHERE job_name = 'foreign'");
        assertThat(claim(1)).extracting(Claimed::jobName).containsExactly("urgent");
        assertThat(claim(10)).extracting(Claimed::jobName).containsExactly("normal");
    }

    @Test
    void aDeadWorkersTaskGoesToTheNextWithALargerToken() {
        UUID run = start("x");
        Claimed first = claim(1).getFirst();
        assertThat(tasks.reap(10)).as("the lease still runs").isZero();
        expire();
        assertThat(tasks.reap(10)).isEqualTo(1);
        until(Duration.ofSeconds(2), tasks::anyReady);
        Claimed second = claim(1).getFirst();
        assertThat(second.fencingToken()).isGreaterThan(first.fencingToken());
        assertThat(second.attempt()).isEqualTo(2);
        assertThat(tasks.end(first.taskId(), first.fencingToken(), AttemptEnd.SUCCEEDED, null)).as("the first worker wakes up").isEqualTo(EndResult.LEASE_LOST);
        assertThat(tasks.heartbeat(List.of(new Held(first.taskId(), first.fencingToken())), LEASE)).isEmpty();
        assertThat(tasks.end(second.taskId(), second.fencingToken(), AttemptEnd.SUCCEEDED, null)).isEqualTo(EndResult.APPLIED);
        assertThat(tasks.end(second.taskId(), second.fencingToken(), AttemptEnd.SUCCEEDED, null)).as("the answer got lost").isEqualTo(EndResult.REPEATED);
        assertThat(runState(run)).isEqualTo("SUCCEEDED");
        assertThat(jobs.attempts(run)).extracting(JobStore.Attempt::outcome).containsExactly("LEASE_EXPIRED", "SUCCEEDED");
    }

    @Test
    void aHeartbeatStopsTheReaper() {
        start("x");
        Claimed c = claim(1).getFirst();
        expire();
        assertThat(tasks.heartbeat(List.of(new Held(c.taskId(), c.fencingToken())), LEASE)).containsExactly(c.taskId());
        assertThat(tasks.reap(10)).isZero();
    }

    @Test
    void aHeartbeatCannotPassTheTimeLimit() {
        start("x");
        Claimed c = claim(1).getFirst();
        sql.update("UPDATE task_run SET started_at = now() - interval '2 minutes'");
        assertThat(tasks.heartbeat(List.of(new Held(c.taskId(), c.fencingToken())), LEASE)).isEmpty();
    }

    @Test
    void failuresAreTriedAgainUntilTheLimitAndARetryStartsAfresh() {
        UUID run = start("x");
        for (int i = 1; i <= 3; i++) {
            until(Duration.ofSeconds(2), tasks::anyReady);
            Claimed c = claim(1).getFirst();
            assertThat(c.attempt()).isEqualTo(i);
            tasks.end(c.taskId(), c.fencingToken(), AttemptEnd.FAILED, "no");
        }
        assertThat(runState(run)).isEqualTo("FAILED");
        assertThat(tasks.retry(run)).isTrue();
        assertThat(claim(1).getFirst().attempt()).isEqualTo(1);
        assertThat(runState(run)).isEqualTo("ACTIVE");
    }

    @Test
    void aTaskThatWasHandedBackKeepsItsAttempts() {
        start("x");
        Claimed c = claim(1).getFirst();
        tasks.end(c.taskId(), c.fencingToken(), AttemptEnd.RELEASED, "shutdown");
        assertThat(claim(1).getFirst().attempt()).isEqualTo(1);
    }

    /** Two parents finish at the same moment, 40 times. The child must start exactly once each time. */
    @Test
    void parentsThatFinishTogetherReleaseTheChildOnce() {
        for (int i = 0; i < 40; i++) {
            UUID run = start("d" + i, task("a"), task("b"), task("join", "a", "b"));
            List<Claimed> parents = claim(10);
            assertThat(parents).hasSize(2);
            CompletableFuture.allOf(parents.stream().map(p -> CompletableFuture.runAsync(() -> tasks.end(p.taskId(), p.fencingToken(), AttemptEnd.SUCCEEDED, null))).toArray(CompletableFuture[]::new)).join();
            List<Claimed> child = claim(10);
            assertThat(child).extracting(Claimed::taskKey).containsExactly("join");
            tasks.end(child.getFirst().taskId(), child.getFirst().fencingToken(), AttemptEnd.SUCCEEDED, null);
            assertThat(runState(run)).isEqualTo("SUCCEEDED");
        }
    }

    @Test
    void aFailureTakesDownOnlyWhatDependsOnItAndRetryRepairsIt() {
        UUID run = start("etl", task("extract"), task("clean", "extract"), task("report", "clean"), task("audit", "extract"));
        end(claim(9).getFirst(), AttemptEnd.SUCCEEDED);
        for (Claimed c : claim(9)) end(c, c.taskKey().equals("clean") ? AttemptEnd.FAILED_FOR_GOOD : AttemptEnd.SUCCEEDED);
        assertThat(states(run)).isEqualTo(Map.of("extract", "SUCCEEDED", "clean", "FAILED", "report", "UPSTREAM_FAILED", "audit", "SUCCEEDED"));
        assertThat(runState(run)).isEqualTo("FAILED");
        tasks.retry(run);
        assertThat(states(run)).isEqualTo(Map.of("extract", "SUCCEEDED", "clean", "READY", "report", "BLOCKED", "audit", "SUCCEEDED"));
        end(claim(9).getFirst(), AttemptEnd.SUCCEEDED);
        end(claim(9).getFirst(), AttemptEnd.SUCCEEDED);
        assertThat(runState(run)).isEqualTo("SUCCEEDED");
    }

    private void end(Claimed c, AttemptEnd e) { assertThat(tasks.end(c.taskId(), c.fencingToken(), e, null)).isEqualTo(EndResult.APPLIED); }

    @Test
    void cancellingStopsEverythingAndTheWorkerHearsIt() {
        UUID run = start("x", task("a"), task("b", "a"));
        Claimed a = claim(1).getFirst();
        assertThat(tasks.cancel(run)).isTrue();
        assertThat(new HashSet<>(states(run).values())).isEqualTo(Set.of("CANCELLED"));
        assertThat(tasks.heartbeat(List.of(new Held(a.taskId(), a.fencingToken())), LEASE)).isEmpty();
        assertThat(tasks.end(a.taskId(), a.fencingToken(), AttemptEnd.SUCCEEDED, null)).isEqualTo(EndResult.LEASE_LOST);
        assertThat(tasks.cancel(run)).isFalse();
    }

    /** Ends, cancels and the reaper all at once on the same runs: no deadlock, and every run comes to an end. */
    @Test
    void everythingAtOnceEndsCleanly() {
        List<UUID> runs = IntStream.range(0, 60).mapToObj(i -> start("m" + i, task("a"), task("b"), task("c", "a", "b"))).toList();
        List<CompletableFuture<?>> all = new java.util.ArrayList<>();
        for (int w = 0; w < 8; w++) all.add(CompletableFuture.runAsync(() -> { for (List<Claimed> c; !(c = claim(3)).isEmpty(); ) c.forEach(x -> tasks.end(x.taskId(), x.fencingToken(), AttemptEnd.SUCCEEDED, null)); }, Thread.ofVirtual()::start));
        all.add(CompletableFuture.runAsync(() -> { for (int i = 0; i < 60; i += 3) tasks.cancel(runs.get(i)); }, Thread.ofVirtual()::start));
        all.add(CompletableFuture.runAsync(() -> { for (int i = 0; i < 20; i++) tasks.reap(100); }, Thread.ofVirtual()::start));
        CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).join();
        for (List<Claimed> c; !(c = claim(50)).isEmpty(); ) c.forEach(x -> tasks.end(x.taskId(), x.fencingToken(), AttemptEnd.SUCCEEDED, null));
        assertThat(count("SELECT count(*) FROM job_run WHERE state = 'ACTIVE'")).isZero();
        assertThat(count("SELECT count(*) FROM task_run WHERE state IN ('READY','RUNNING','BLOCKED')")).isZero();
    }

    @Test
    void oldHistoryGoesWithItsTasks() {
        UUID run = start("x");
        end(claim(1).getFirst(), AttemptEnd.SUCCEEDED);
        assertThat(tasks.deleteFinishedBefore(Duration.ofDays(1), 100)).isZero();
        sql.update("UPDATE job_run SET finished_at = now() - interval '2 days'");
        assertThat(tasks.deleteFinishedBefore(Duration.ofDays(1), 100)).isEqualTo(1);
        assertThat(jobs.tasks(run)).isEmpty();
    }
}
