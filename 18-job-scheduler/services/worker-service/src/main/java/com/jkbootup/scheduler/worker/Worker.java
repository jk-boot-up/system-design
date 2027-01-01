package com.jkbootup.scheduler.worker;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongSupplier;

/**
 * Claims tasks up to a limit, runs each on a virtual thread, and keeps their leases alive.
 *
 * <p>The worker also watches the leases with its own timer. When it cannot reach the scheduler, it stops a task shortly before the lease ends, because
 * from then on another worker may start the same task. This lowers the number of double runs but cannot bring it to zero: a frozen process does not
 * notice that time passes. The fencing token closes that gap, at the place where the effect happens.
 */
public final class Worker implements AutoCloseable {
    private static final Duration SAFETY = Duration.ofSeconds(1);

    private static final class Held {
        final Task task;
        final long timeLimitNanos;
        volatile Thread thread;
        volatile long deadlineNanos;
        volatile String stopped;                     // why this attempt was told to stop, or null
        Held(Task task, long now, long deadlineNanos) {
            this.task = task; this.deadlineNanos = deadlineNanos; this.timeLimitNanos = now + Duration.ofMillis(task.timeoutMs()).toNanos();
        }
    }

    public final LongAdder succeeded = new LongAdder(), failed = new LongAdder(), abandoned = new LongAdder(), refused = new LongAdder(), released = new LongAdder();

    private final Scheduler scheduler;
    private final Map<String, Handler> handlers;
    private final int slots;
    private final LongSupplier nanos;
    private final Semaphore free;
    private final Map<UUID, Held> held = new ConcurrentHashMap<>();
    private volatile boolean stopping;
    private volatile long leaseMs = 15_000;
    private Thread claimer, heart;

    public Worker(Scheduler scheduler, Map<String, Handler> handlers, int slots, LongSupplier nanos) {
        this.scheduler = scheduler; this.handlers = handlers; this.slots = slots; this.nanos = nanos; this.free = new Semaphore(slots);
    }

    public Worker start() {
        claimer = Thread.ofPlatform().name("claim").start(this::claimLoop);
        heart = Thread.ofPlatform().name("heartbeat").start(this::heartLoop);
        return this;
    }

    public int running() { return held.size(); }

    private void claimLoop() {
        int errors = 0;
        while (!stopping) {
            try {
                free.acquire();                                       // wait until at least one slot is free, then ask for as many as there are
                int n = 1 + free.drainPermits();
                int used = 0;
                try {
                    long before = nanos.getAsLong();                  // the lease starts after this moment, so judging by it is on the safe side
                    Scheduler.Claim c = scheduler.claim(Math.min(n, 100), 15_000);
                    leaseMs = c.leaseMs();
                    for (Task t : c.tasks()) { launch(t, deadline(before)); used++; }
                    errors = 0;
                } finally {
                    free.release(n - used);
                }
            } catch (InterruptedException e) {
                return;
            } catch (IOException | RuntimeException e) {
                if (stopping) return;
                log("claiming failed: " + e.getMessage());
                try { Thread.sleep(ThreadLocalRandom.current().nextLong(Math.min(5_000, 100L << Math.min(errors++, 6))) + 1); } catch (InterruptedException stop) { return; }
            }
        }
    }

    private long deadline(long before) { return before + Duration.ofMillis(leaseMs).minus(SAFETY).toNanos(); }

    private void launch(Task t, long deadline) {
        Held h = new Held(t, nanos.getAsLong(), deadline);
        held.put(t.taskId(), h);
        Thread thread = Thread.ofVirtual().name("task-" + t.taskId()).unstarted(() -> run(h));
        h.thread = thread;
        thread.start();
    }

    private void run(Held h) {
        Task t = h.task;
        try {
            Scheduler.Outcome outcome;
            String error = null;
            try {
                Handler handler = handlers.get(t.handler());
                if (handler == null) throw new Handler.Permanent("this worker has no handler " + t.handler());
                handler.run(t);
                outcome = Scheduler.Outcome.SUCCEEDED;
            } catch (Handler.Permanent e) {
                outcome = Scheduler.Outcome.FAILED_FOR_GOOD;
                error = e.getMessage();
            } catch (Throwable e) {                                   // also an Error: one bad task must not leave its lease hanging
                outcome = stopping && "shutdown".equals(h.stopped) ? Scheduler.Outcome.RELEASED : Scheduler.Outcome.FAILED;
                error = h.stopped != null ? h.stopped : String.valueOf(e.getMessage() == null ? e : e.getMessage());
            }
            Thread.interrupted();                                     // a late interrupt must not break the report
            if ("lease lost".equals(h.stopped)) { abandoned.increment(); return; }      // no longer ours to report
            report(t, outcome, error);
        } finally {
            held.remove(t.taskId());
            free.release();
        }
    }

    /** The work is done but the books are not. Try for a while: every try that gets through saves a second run of the whole task. */
    private void report(Task t, Scheduler.Outcome outcome, String error) {
        for (int i = 0; i < 6; i++) {
            try {
                if (!scheduler.end(t, outcome, error)) { refused.increment(); log("the scheduler refused the end of " + t.jobName() + "/" + t.taskKey() + ": token " + t.fencingToken() + " is old"); return; }
                (outcome == Scheduler.Outcome.SUCCEEDED ? succeeded : outcome == Scheduler.Outcome.RELEASED ? released : failed).increment();
                return;
            } catch (IOException | RuntimeException e) {
                try { Thread.sleep(ThreadLocalRandom.current().nextLong(100L << i) + 1); } catch (InterruptedException stop) { return; }
            } catch (InterruptedException e) {
                return;
            }
        }
        log("could not report the end of " + t.taskId() + "; its lease will run out and it will run again");
    }

    private void heartLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            try { Thread.sleep(Math.clamp(leaseMs / 12, 20, 250)); } catch (InterruptedException e) { return; }
            beat();
        }
    }

    private long lastBeat = Long.MIN_VALUE;

    /** Deadlines are checked several times a second; the scheduler is asked once per third of a lease. */
    void beat() {
        long now = nanos.getAsLong();
        List<Held> all = List.copyOf(held.values());
        if (!all.isEmpty() && (lastBeat == Long.MIN_VALUE || now - lastBeat >= Duration.ofMillis(leaseMs / 3).toNanos())) {
            lastBeat = now;
            try {
                Set<UUID> ours = scheduler.heartbeat(all.stream().map(h -> h.task).toList());
                for (Held h : all) if (ours.contains(h.task.taskId())) h.deadlineNanos = deadline(now); else stop(h, "lease lost");
            } catch (IOException | RuntimeException e) {
                log("heartbeat failed: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        long later = nanos.getAsLong();
        for (Held h : all) {
            if (later - h.deadlineNanos >= 0) stop(h, "lease lost");
            else if (later - h.timeLimitNanos >= 0) stop(h, "time limit of " + h.task.timeoutMs() + " ms passed");
        }
    }

    private void stop(Held h, String why) {
        if (h.stopped != null || !held.containsKey(h.task.taskId())) return;
        h.stopped = why;
        if (h.thread != null) h.thread.interrupt();
    }

    /** Stop claiming, give running tasks time to finish, then hand back the rest so that others can start them at once. */
    public void drain(Duration limit) {
        stopping = true;
        claimer.interrupt();
        long end = System.nanoTime() + limit.toNanos();
        while (!held.isEmpty() && System.nanoTime() < end) sleep(20);
        held.values().forEach(h -> stop(h, "shutdown"));
        long more = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (!held.isEmpty() && System.nanoTime() < more) sleep(20);
        heart.interrupt();
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    @Override public void close() { drain(Duration.ofSeconds(20)); }

    static void log(String message) { System.out.println(java.time.Instant.now() + " " + message); }
}
