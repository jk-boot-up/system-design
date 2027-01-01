package com.jkbootup.scheduler.api;

import com.jkbootup.scheduler.SchedulerProperties;
import com.jkbootup.scheduler.api.Dtos.ClaimRequest;
import com.jkbootup.scheduler.api.Dtos.ClaimResponse;
import com.jkbootup.scheduler.api.Dtos.ClaimedTask;
import com.jkbootup.scheduler.api.Dtos.EndRequest;
import com.jkbootup.scheduler.api.Dtos.HeartbeatRequest;
import com.jkbootup.scheduler.api.Dtos.HeartbeatResponse;
import com.jkbootup.scheduler.core.AttemptEnd;
import com.jkbootup.scheduler.core.TimeSource;
import com.jkbootup.scheduler.node.ReadySignal;
import com.jkbootup.scheduler.store.TaskStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** The whole worker protocol: three calls. A worker can be written in any language that speaks HTTP. */
@RestController
@RequestMapping("/v1/tasks")
class TaskController {
    private static final int MAX_CLAIM = 100, MAX_WAIT_MS = 20_000, MAX_ERROR = 2_000;

    private final TaskStore tasks;
    private final ReadySignal ready;
    private final Duration lease;
    private final JsonMapper json;
    private final MeterRegistry meters;
    private final TimeSource time;

    TaskController(TaskStore tasks, ReadySignal ready, SchedulerProperties p, JsonMapper json, MeterRegistry meters, TimeSource time) {
        this.tasks = tasks; this.ready = ready; this.lease = p.taskLease(); this.json = json; this.meters = meters; this.time = time;
    }

    /** Waits up to {@code waitMs} for work. The request sits on a virtual thread, so a waiting worker costs memory only. */
    @PostMapping("/claim")
    ClaimResponse claim(@RequestBody ClaimRequest r) throws InterruptedException {
        worker(r.workerId());
        if (r.handlers() == null || r.handlers().isEmpty() || r.handlers().size() > 100) throw ApiProblem.invalid("name 1 to 100 handlers");
        int max = JobRules.in("max", r.max(), 1, 1, MAX_CLAIM);
        long end = System.nanoTime() + Duration.ofMillis(JobRules.in("waitMs", r.waitMs(), 0, 0, MAX_WAIT_MS)).toNanos();
        while (true) {
            long seen = ready.version();                             // before the look, so that a signal during the look is not lost
            List<TaskStore.Claimed> got = tasks.claim(r.workerId(), r.handlers(), max, lease);
            long left = end - System.nanoTime();
            if (!got.isEmpty() || left <= 0 || ready.closed()) return response(got);
            ready.await(seen, Duration.ofNanos(left));
        }
    }

    private ClaimResponse response(List<TaskStore.Claimed> got) {
        got.forEach(c -> meters.timer("scheduler.start.lag").record(Math.max(0, time.millis() - c.scheduledFor().toEpochMilli()), TimeUnit.MILLISECONDS));
        return new ClaimResponse(lease.toMillis(), got.stream().map(c -> new ClaimedTask(c.taskId(), c.runId(), c.jobName(), c.taskKey(), c.handler(), json.readTree(c.payload()),
                c.attempt(), c.maxAttempts(), c.fencingToken(), c.timeoutMs(), c.scheduledFor())).toList());
    }

    @PostMapping("/heartbeat")
    HeartbeatResponse heartbeat(@RequestBody HeartbeatRequest r) {
        worker(r.workerId());
        if (r.tasks() == null || r.tasks().size() > 1000) throw ApiProblem.invalid("name at most 1000 tasks");
        r.tasks().forEach(t -> { if (t.taskId() == null || t.fencingToken() == null) throw ApiProblem.invalid("every task needs taskId and fencingToken"); });
        return new HeartbeatResponse(lease.toMillis(), List.copyOf(tasks.heartbeat(r.tasks().stream().map(t -> new TaskStore.Held(t.taskId(), t.fencingToken())).toList(), lease)));
    }

    @PostMapping("/{id}/end")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void end(@PathVariable UUID id, @RequestBody EndRequest r) {
        if (r.fencingToken() == null || r.outcome() == null || r.outcome() == AttemptEnd.LEASE_EXPIRED)
            throw ApiProblem.invalid("send fencingToken and outcome: SUCCEEDED, FAILED, FAILED_FOR_GOOD or RELEASED");
        String error = r.error() == null || r.error().length() <= MAX_ERROR ? r.error() : r.error().substring(0, MAX_ERROR);
        switch (tasks.end(id, r.fencingToken(), r.outcome(), error)) {
            case APPLIED -> meters.counter("scheduler.attempts", "outcome", r.outcome().name()).increment();
            case REPEATED -> { }
            case LEASE_LOST -> {
                meters.counter("scheduler.end.fenced").increment();
                throw new ApiProblem(HttpStatus.CONFLICT, "lease-lost", "this attempt is over: the token is not the current one");
            }
            case UNKNOWN_TASK -> throw ApiProblem.missing("task");
        }
    }

    private static void worker(String id) {
        if (id == null || !id.matches("[A-Za-z0-9._-]{1,100}")) throw ApiProblem.invalid("workerId has 1 to 100 letters, digits, dots, dashes or underscores");
    }
}
