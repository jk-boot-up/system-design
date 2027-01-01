package com.jkbootup.scheduler.worker;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** One attempt, as the scheduler hands it out. */
public record Task(UUID taskId, UUID runId, String jobName, String taskKey, String handler, JsonNode payload, int attempt, int maxAttempts, long fencingToken,
                   int timeoutMs, String scheduledFor) {
    /** The same for every attempt of this task, so a target can recognise work it has already done. */
    public String effectKey() { return runId + "/" + taskKey; }
}
