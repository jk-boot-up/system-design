package com.jkbootup.scheduler.core;

import java.time.Duration;
import java.util.random.RandomGenerator;

/**
 * Exponential backoff with full jitter: the delay before attempt n+1 is a random time between zero and min(cap, base × 2^(n-1)).
 *
 * <p>The random part matters more than the exponent. When a dependency fails, all its callers fail in the same instant; without jitter they all come back
 * in the same instant too, and knock it over again.
 */
public record Backoff(Duration base, Duration cap) {
    public Duration ceiling(int failedAttempts) {
        long limit = cap.toMillis();
        int shift = Math.min(Math.max(failedAttempts - 1, 0), 40);
        long raw = base.toMillis() > limit >> shift ? limit : base.toMillis() << shift;      // compare before the shift: no overflow
        return Duration.ofMillis(Math.min(limit, raw));
    }

    public Duration delay(int failedAttempts, RandomGenerator random) {
        return Duration.ofMillis(random.nextLong(ceiling(failedAttempts).toMillis() + 1));
    }
}
