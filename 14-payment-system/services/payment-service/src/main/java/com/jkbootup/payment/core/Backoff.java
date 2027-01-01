package com.jkbootup.payment.core;

import java.time.Duration;
import java.util.random.RandomGenerator;

/**
 * How long to wait before asking the provider again: the limit doubles with each attempt, and the wait is a random point in its upper half.
 * Random, because a provider that comes back after an outage would otherwise be hit by every waiting payment in the same second. Not from
 * zero, because an immediate repeat of a call that just timed out is wasted.
 */
public record Backoff(Duration base, Duration cap, RandomGenerator random) {
    public Duration after(int attempts) {
        long limit = Math.min(cap.toMillis(), base.toMillis() << Math.min(20, Math.max(0, attempts - 1)));
        return Duration.ofMillis(limit / 2 + random.nextLong(limit / 2 + 1));
    }
}
