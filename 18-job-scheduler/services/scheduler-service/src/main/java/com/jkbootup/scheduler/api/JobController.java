package com.jkbootup.scheduler.api;

import com.jkbootup.scheduler.api.Dtos.FireTime;
import com.jkbootup.scheduler.api.Dtos.JobPage;
import com.jkbootup.scheduler.api.Dtos.JobRequest;
import com.jkbootup.scheduler.api.Dtos.JobView;
import com.jkbootup.scheduler.api.Dtos.PreviewRequest;
import com.jkbootup.scheduler.api.Dtos.TaskView;
import com.jkbootup.scheduler.SchedulerProperties;
import com.jkbootup.scheduler.core.CronExpression;
import com.jkbootup.scheduler.core.TimeSource;
import com.jkbootup.scheduler.store.FireStore;
import com.jkbootup.scheduler.store.JobSpec;
import com.jkbootup.scheduler.store.JobStore;
import com.jkbootup.scheduler.store.TaskStore;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** For the people and services that own jobs. Every write may be repeated without harm. */
@RestController
@RequestMapping("/v1")
class JobController {
    private final JobStore jobs;
    private final FireStore fire;
    private final TaskStore tasks;
    private final TimeSource time;
    private final JsonMapper json;
    private final int maxJobs;

    JobController(JobStore jobs, FireStore fire, TaskStore tasks, TimeSource time, JsonMapper json, SchedulerProperties p) {
        this.jobs = jobs; this.fire = fire; this.tasks = tasks; this.time = time; this.json = json; this.maxJobs = p.maxJobsPerTenant();
    }

    /** The name is chosen by the client, so this is a PUT: sending it again changes nothing. */
    @PutMapping("/jobs/{name}")
    JobView put(@RequestAttribute(AccessFilter.TENANT) String tenant, @PathVariable String name, @RequestBody JobRequest body) {
        return view(jobs.put(tenant, JobRules.check(name, body, time.now()), maxJobs));
    }

    @GetMapping("/jobs/{name}")
    JobView get(@RequestAttribute(AccessFilter.TENANT) String tenant, @PathVariable String name) { return view(job(tenant, name)); }

    @GetMapping("/jobs")
    JobPage list(@RequestAttribute(AccessFilter.TENANT) String tenant, @RequestParam(defaultValue = "") String after, @RequestParam(defaultValue = "50") int limit) {
        int n = JobRules.in("limit", limit, 50, 1, 200);
        List<JobView> page = jobs.list(tenant, after, n).stream().map(this::view).toList();
        return new JobPage(page, page.size() == n ? page.getLast().name() : null);
    }

    @DeleteMapping("/jobs/{name}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@RequestAttribute(AccessFilter.TENANT) String tenant, @PathVariable String name) { jobs.delete(tenant, name); }

    @PostMapping("/jobs/{name}/pause")
    JobView pause(@RequestAttribute(AccessFilter.TENANT) String tenant, @PathVariable String name) {
        return view(jobs.pause(tenant, name).orElseThrow(() -> ApiProblem.missing("job")));
    }

    @PostMapping("/jobs/{name}/resume")
    JobView resume(@RequestAttribute(AccessFilter.TENANT) String tenant, @PathVariable String name) {
        return view(jobs.resume(tenant, name).orElseThrow(() -> ApiProblem.missing("job")));
    }

    @PostMapping("/jobs/{name}/runs")
    ResponseEntity<JobStore.Run> runNow(@RequestAttribute(AccessFilter.TENANT) String tenant, @PathVariable String name,
                                        @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        if (key == null || key.isBlank() || key.length() > 100) throw ApiProblem.invalid("send an Idempotency-Key header of 1 to 100 characters");
        FireStore.Triggered t = fire.trigger(job(tenant, name), key);
        return ResponseEntity.status(t.created() ? HttpStatus.CREATED : HttpStatus.OK).body(jobs.run(tenant, t.runId()).orElseThrow(() -> ApiProblem.missing("run")));
    }

    @GetMapping("/jobs/{name}/runs")
    List<JobStore.Run> runs(@RequestAttribute(AccessFilter.TENANT) String tenant, @PathVariable String name, @RequestParam(defaultValue = "20") int limit) {
        return jobs.runs(job(tenant, name).id(), JobRules.in("limit", limit, 20, 1, 200));
    }

    @GetMapping("/runs/{id}")
    Map<String, Object> run(@RequestAttribute(AccessFilter.TENANT) String tenant, @PathVariable UUID id) {
        JobStore.Run r = jobs.run(tenant, id).orElseThrow(() -> ApiProblem.missing("run"));
        return Map.of("run", r, "tasks", jobs.tasks(id), "attempts", jobs.attempts(id));
    }

    @PostMapping("/runs/{id}/cancel")
    Map<String, Object> cancel(@RequestAttribute(AccessFilter.TENANT) String tenant, @PathVariable UUID id) {
        run(tenant, id);
        tasks.cancel(id);
        return run(tenant, id);
    }

    @PostMapping("/runs/{id}/retry")
    Map<String, Object> retry(@RequestAttribute(AccessFilter.TENANT) String tenant, @PathVariable UUID id) {
        JobStore.Run r = jobs.run(tenant, id).orElseThrow(() -> ApiProblem.missing("run"));
        if (!tasks.retry(id) && !r.state().equals("ACTIVE")) throw new ApiProblem(HttpStatus.CONFLICT, "not-failed", "only a failed run can be retried; this one is " + r.state());
        return run(tenant, id);
    }

    /** Shows when an expression fires before anybody relies on it; most useful around a change of the clocks. */
    @PostMapping("/schedules/preview")
    List<FireTime> preview(@RequestBody PreviewRequest r) {
        int count = JobRules.in("count", r.count(), 5, 1, 50);
        try {
            CronExpression cron = CronExpression.parse(r.cron());
            ZoneId zone = ZoneId.of(r.zone() == null ? "UTC" : r.zone());
            List<FireTime> out = new ArrayList<>();
            var next = cron.next(r.from() == null ? time.now() : r.from(), zone);
            while (next.isPresent() && out.size() < count) {
                Instant at = next.get();
                out.add(new FireTime(at, at.atZone(zone).toOffsetDateTime().toString()));
                next = cron.next(at, zone);
            }
            return out;
        } catch (IllegalArgumentException | DateTimeException e) {
            throw ApiProblem.invalid(e.getMessage());
        }
    }

    private JobStore.Job job(String tenant, String name) { return jobs.find(tenant, name, false).orElseThrow(() -> ApiProblem.missing("job")); }

    private JobView view(JobStore.Job j) {
        JobSpec s = j.spec();
        return new JobView(j.id(), s.name(), j.state(), j.shard(), s.cron(), s.zone(), s.runAt(), j.nextFireAt(), s.misfirePolicy(), s.misfireGraceMs(), s.maxCatchUp(),
                s.allowOverlap(), s.spreadMs(), s.priority(), s.tasks().stream().map(t -> new TaskView(t.key(), t.handler(), json.readTree(t.payload()), t.dependsOn(),
                t.maxAttempts(), t.backoffBaseMs(), t.backoffCapMs(), t.timeoutMs())).toList());
    }
}
