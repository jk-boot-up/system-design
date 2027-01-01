package com.jkbootup.scheduler.api;

import com.jkbootup.scheduler.core.AttemptEnd;
import com.jkbootup.scheduler.core.MisfirePolicy;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** What goes over the wire. Fields left out of a request are null and get their default in {@link JobRules}. */
final class Dtos {
    private Dtos() {}

    record JobRequest(String cron, String zone, Instant runAt, MisfirePolicy misfirePolicy, Integer misfireGraceMs, Integer maxCatchUp, Boolean allowOverlap,
                      Integer spreadMs, Integer priority, List<TaskRequest> tasks) {}
    record TaskRequest(String key, String handler, JsonNode payload, List<String> dependsOn, Integer maxAttempts, Integer backoffBaseMs, Integer backoffCapMs,
                       Integer timeoutMs) {}

    record JobView(UUID id, String name, String state, int shard, String cron, String zone, Instant runAt, Instant nextFireAt, MisfirePolicy misfirePolicy,
                   int misfireGraceMs, int maxCatchUp, boolean allowOverlap, int spreadMs, int priority, List<TaskView> tasks) {}
    record TaskView(String key, String handler, JsonNode payload, List<String> dependsOn, int maxAttempts, int backoffBaseMs, int backoffCapMs, int timeoutMs) {}
    record JobPage(List<JobView> jobs, String nextAfter) {}

    record PreviewRequest(String cron, String zone, Instant from, Integer count) {}
    record FireTime(Instant at, String local) {}

    record ClaimRequest(String workerId, List<String> handlers, Integer max, Integer waitMs) {}
    record ClaimedTask(UUID taskId, UUID runId, String jobName, String taskKey, String handler, JsonNode payload, int attempt, int maxAttempts, long fencingToken,
                       int timeoutMs, Instant scheduledFor) {}
    record ClaimResponse(long leaseMs, List<ClaimedTask> tasks) {}
    record HeldTask(UUID taskId, Long fencingToken) {}
    record HeartbeatRequest(String workerId, List<HeldTask> tasks) {}
    record HeartbeatResponse(long leaseMs, List<UUID> held) {}
    record EndRequest(Long fencingToken, AttemptEnd outcome, String error) {}
}
