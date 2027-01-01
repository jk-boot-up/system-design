package com.jkbootup.scheduler.store;

import com.jkbootup.scheduler.core.MisfirePolicy;
import com.jkbootup.scheduler.core.Schedule;
import java.time.Instant;
import java.util.List;

/** A checked job definition, ready to be stored. */
public record JobSpec(String name, String cron, String zone, Instant runAt, MisfirePolicy misfirePolicy, int misfireGraceMs, int maxCatchUp,
                      boolean allowOverlap, int spreadMs, int priority, List<TaskSpec> tasks) {
    public record TaskSpec(String key, String handler, String payload, List<String> dependsOn, int maxAttempts, int backoffBaseMs, int backoffCapMs,
                           int timeoutMs) {}

    public Schedule schedule() { return Schedule.of(cron, zone, runAt); }
}
