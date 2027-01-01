package com.jkbootup.scheduler.worker;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.json.JsonMapper;

@Timeout(30)
class WorkerTest {
    /** A scheduler made of lists, which can be told to fail. */
    private static final class FakeScheduler implements Scheduler {
        final Queue<Task> waiting = new ConcurrentLinkedQueue<>();
        final List<String> ends = java.util.Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger beats = new AtomicInteger(), endFailures = new AtomicInteger(), claimFailures = new AtomicInteger();
        volatile long leaseMs = 3_000;
        volatile boolean beatsFail, takenAway, refuseEnd;

        @Override public Claim claim(int max, int waitMs) throws IOException, InterruptedException {
            if (claimFailures.getAndDecrement() > 0) throw new IOException("scheduler away");
            List<Task> out = new ArrayList<>();
            for (Task t; out.size() < max && (t = waiting.poll()) != null; ) out.add(t);
            if (out.isEmpty()) Thread.sleep(5);
            return new Claim(leaseMs, out);
        }

        @Override public Set<UUID> heartbeat(List<Task> held) throws IOException {
            beats.incrementAndGet();
            if (beatsFail) throw new IOException("scheduler away");
            return takenAway ? Set.of() : held.stream().map(Task::taskId).collect(Collectors.toSet());
        }

        @Override public boolean end(Task t, Outcome o, String error) throws IOException {
            if (endFailures.getAndDecrement() > 0) throw new IOException("answer lost");
            if (refuseEnd) return false;
            ends.add(t.taskKey() + ":" + o + (error == null ? "" : ":" + error));
            return true;
        }
    }

    private final FakeScheduler scheduler = new FakeScheduler();
    private Worker worker;

    private static Task task(String key, String handler, int timeoutMs) {
        return new Task(UUID.randomUUID(), UUID.randomUUID(), "job", key, handler, JsonMapper.builder().build().readTree("{}"), 1, 3, 7, timeoutMs, "2027-01-01T00:00:00Z");
    }

    private void start(int slots, Map<String, Handler> handlers) { worker = new Worker(scheduler, handlers, slots, System::nanoTime).start(); }

    private static void until(BooleanSupplier c) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!c.getAsBoolean()) { if (System.nanoTime() > end) throw new AssertionError("waited too long"); Thread.sleep(5); }
    }

    @AfterEach
    void stop() { if (worker != null) worker.drain(Duration.ZERO); }

    @Test
    void reportsEveryKindOfEnd() throws Exception {
        scheduler.waiting.addAll(List.of(task("ok", "ok", 5_000), task("again", "again", 5_000), task("never", "never", 5_000), task("unknown", "nobody", 5_000)));
        start(4, Map.of("ok", t -> { }, "again", t -> { throw new IllegalStateException("later"); }, "never", t -> { throw new Handler.Permanent("bad input"); }));
        until(() -> scheduler.ends.size() == 4);
        assertThat(scheduler.ends).containsExactlyInAnyOrder("ok:SUCCEEDED", "again:FAILED:later", "never:FAILED_FOR_GOOD:bad input", "unknown:FAILED_FOR_GOOD:this worker has no handler nobody");
    }

    @Test
    void neverRunsMoreThanItsSlots() throws Exception {
        AtomicInteger now = new AtomicInteger(), most = new AtomicInteger();
        for (int i = 0; i < 60; i++) scheduler.waiting.add(task("t" + i, "w", 5_000));
        start(5, Map.of("w", t -> { most.accumulateAndGet(now.incrementAndGet(), Math::max); Thread.sleep(5); now.decrementAndGet(); }));
        until(() -> scheduler.ends.size() == 60);
        assertThat(most.get()).isBetween(2, 5);
    }

    @Test
    void anErrorDoesNotKillTheWorker() throws Exception {
        scheduler.waiting.add(task("bad", "bad", 5_000));
        start(1, Map.of("bad", t -> { throw new StackOverflowError(); }, "ok", t -> { }));
        until(() -> scheduler.ends.size() == 1);
        scheduler.waiting.add(task("ok", "ok", 5_000));
        until(() -> scheduler.ends.size() == 2);
    }

    @Test
    void aTaskIsStoppedWhenTheSchedulerGaveItAway() throws Exception {
        scheduler.leaseMs = 1_500;
        scheduler.takenAway = true;
        CountDownLatch interrupted = new CountDownLatch(1);
        scheduler.waiting.add(task("long", "long", 60_000));
        start(1, Map.of("long", t -> { try { Thread.sleep(60_000); } catch (InterruptedException e) { interrupted.countDown(); throw e; } }));
        assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
        until(() -> worker.abandoned.sum() == 1);
        assertThat(scheduler.ends).as("not ours to report").isEmpty();
    }

    @Test
    void aTaskIsStoppedBeforeTheLeaseEndsWhenNobodyAnswers() throws Exception {
        scheduler.beatsFail = true;
        long start = System.nanoTime();
        scheduler.waiting.add(task("long", "long", 60_000));
        start(1, Map.of("long", t -> Thread.sleep(60_000)));
        until(() -> worker.abandoned.sum() == 1);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(1_500), Duration.ofMillis(3_000));
    }

    @Test
    void theTimeLimitEndsATaskAndIsReported() throws Exception {
        scheduler.waiting.add(task("slow", "slow", 300));
        start(1, Map.of("slow", t -> Thread.sleep(60_000)));
        until(() -> scheduler.ends.size() == 1);
        assertThat(scheduler.ends).containsExactly("slow:FAILED:time limit of 300 ms passed");
    }

    @Test
    void aLostAnswerIsReportedAgainWithoutRunningAgain() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        scheduler.endFailures.set(3);
        scheduler.waiting.add(task("once", "count", 5_000));
        start(1, Map.of("count", t -> runs.incrementAndGet()));
        until(() -> scheduler.ends.size() == 1);
        assertThat(runs).hasValue(1);
    }

    @Test
    void anOldTokenIsCountedAsRefused() throws Exception {
        scheduler.refuseEnd = true;
        scheduler.waiting.add(task("old", "ok", 5_000));
        start(1, Map.of("ok", t -> { }));
        until(() -> worker.refused.sum() == 1);
    }

    @Test
    void claimingGoesOnAfterAnOutage() throws Exception {
        scheduler.claimFailures.set(4);
        scheduler.waiting.add(task("ok", "ok", 5_000));
        start(1, Map.of("ok", t -> { }));
        until(() -> scheduler.ends.size() == 1);
    }

    @Test
    void aPlannedStopFinishesShortTasksAndHandsBackLongOnes() throws Exception {
        scheduler.waiting.addAll(List.of(task("short", "short", 60_000), task("long", "long", 60_000)));
        start(2, Map.of("short", t -> Thread.sleep(200), "long", t -> Thread.sleep(60_000)));
        until(() -> worker.running() == 2);
        worker.drain(Duration.ofMillis(800));
        assertThat(scheduler.ends).containsExactly("short:SUCCEEDED", "long:RELEASED:shutdown");
    }
}
