package com.jkbootup.scheduler.core;

import java.time.Duration;
import java.util.random.RandomGenerator;

/** How one attempt of a task ended, and what that means for the task. */
public enum AttemptEnd {
    SUCCEEDED, FAILED, FAILED_FOR_GOOD, LEASE_EXPIRED,
    /** The worker is shutting down and gives the task back untouched. It is not the task's fault, so the attempt is not counted. */
    RELEASED;

    public record Next(TaskState state, Duration delay, int attempts) {}

    public Next apply(int attempt, int maxAttempts, Backoff backoff, RandomGenerator random) {
        return switch (this) {
            case SUCCEEDED -> new Next(TaskState.SUCCEEDED, Duration.ZERO, attempt);
            case FAILED_FOR_GOOD -> new Next(TaskState.FAILED, Duration.ZERO, attempt);
            case RELEASED -> new Next(TaskState.READY, Duration.ZERO, attempt - 1);
            // A lost lease costs an attempt. A task that kills its worker (out of memory, say) would otherwise be tried for ever.
            case FAILED, LEASE_EXPIRED -> attempt >= maxAttempts ? new Next(TaskState.FAILED, Duration.ZERO, attempt)
                    : new Next(TaskState.READY, backoff.delay(attempt, random), attempt);
        };
    }
}
