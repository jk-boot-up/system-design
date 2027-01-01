package com.jkbootup.scheduler.api;

import com.jkbootup.scheduler.api.Dtos.JobRequest;
import com.jkbootup.scheduler.api.Dtos.TaskRequest;
import com.jkbootup.scheduler.core.Dag;
import com.jkbootup.scheduler.core.MisfirePolicy;
import com.jkbootup.scheduler.core.Schedule;
import com.jkbootup.scheduler.store.JobSpec;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Turns a request into a job definition with every default filled in, or says what is wrong with it. */
final class JobRules {
    static final int MAX_TASKS = 50, MAX_PAYLOAD = 8 * 1024;
    private static final int DAY = (int) Duration.ofDays(1).toMillis();

    private JobRules() {}

    static JobSpec check(String name, JobRequest r, Instant now) {
        if (!name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")) throw ApiProblem.invalid("a job name has 1 to 100 letters, digits, dots, dashes or underscores");
        if (r.cron() != null && r.runAt() != null) throw ApiProblem.invalid("give 'cron' or 'runAt', not both");
        String zone = r.zone() == null ? "UTC" : r.zone();
        try {
            Schedule s = Schedule.of(r.cron(), zone, r.runAt());
            if (r.cron() != null && s.next(now).isEmpty()) throw ApiProblem.invalid("this cron expression never fires");
        } catch (DateTimeException e) {
            throw ApiProblem.invalid("unknown time zone '" + zone + "'; use a region such as Europe/Berlin");
        } catch (IllegalArgumentException e) {
            throw ApiProblem.invalid(e.getMessage());
        }
        MisfirePolicy policy = r.misfirePolicy() == null ? MisfirePolicy.FIRE_ONCE : r.misfirePolicy();
        boolean overlap = r.allowOverlap() == null || r.allowOverlap();
        if (policy == MisfirePolicy.FIRE_ALL && !overlap) throw ApiProblem.invalid("FIRE_ALL makes several runs at once, so it needs allowOverlap");
        return new JobSpec(name, r.cron(), zone, r.runAt(), policy, in("misfireGraceMs", r.misfireGraceMs(), 5_000, 100, DAY),
                in("maxCatchUp", r.maxCatchUp(), 24, 1, 100), overlap, in("spreadMs", r.spreadMs(), 0, 0, 3_600_000), in("priority", r.priority(), 5, 0, 9), tasks(r.tasks()));
    }

    private static List<JobSpec.TaskSpec> tasks(List<TaskRequest> tasks) {
        if (tasks == null || tasks.isEmpty() || tasks.size() > MAX_TASKS) throw ApiProblem.invalid("a job has 1 to " + MAX_TASKS + " tasks");
        List<JobSpec.TaskSpec> out = new ArrayList<>();
        Map<String, List<String>> graph = new LinkedHashMap<>();
        for (TaskRequest t : tasks) {
            String key = t.key() == null && tasks.size() == 1 ? "main" : t.key();
            if (key == null || !key.matches("[A-Za-z0-9_-]{1,60}")) throw ApiProblem.invalid("every task needs a key of letters, digits, dashes or underscores");
            if (t.handler() == null || !t.handler().matches("[a-z0-9-]{1,60}")) throw ApiProblem.invalid("task '" + key + "' needs a handler");
            String payload = t.payload() == null ? "{}" : t.payload().toString();
            if (payload.length() > MAX_PAYLOAD) throw ApiProblem.invalid("the payload of task '" + key + "' is over 8 KiB; store the data elsewhere and send its address");
            List<String> deps = t.dependsOn() == null ? List.of() : t.dependsOn().stream().distinct().toList();
            if (graph.put(key, deps) != null) throw ApiProblem.invalid("two tasks have the key '" + key + "'");
            int base = in("backoffBaseMs", t.backoffBaseMs(), 1_000, 10, DAY);
            out.add(new JobSpec.TaskSpec(key, t.handler(), payload, deps, in("maxAttempts", t.maxAttempts(), 3, 1, 50), base,
                    in("backoffCapMs", t.backoffCapMs(), Math.max(base, 60_000), base, DAY), in("timeoutMs", t.timeoutMs(), 60_000, 100, DAY)));
        }
        try { new Dag(graph); } catch (IllegalArgumentException e) { throw ApiProblem.invalid(e.getMessage()); }
        return out;
    }

    static int in(String field, Integer value, int otherwise, int min, int max) {
        if (value == null) return otherwise;
        if (value < min || value > max) throw ApiProblem.invalid(field + " must be from " + min + " to " + max);
        return value;
    }
}
