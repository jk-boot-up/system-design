package com.jkbootup.ratelimiter.algo;

import java.time.Duration;

/**
 * {@code limit} requests per {@code period}. For a token bucket, {@code burst} is the bucket capacity (at least 1; it may be smaller or larger than {@code limit});
 * a sliding window ignores it.
 */
public record Rule(String id, Algorithm algorithm, long limit, Duration period, long burst) {
    public Rule {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("rule id is required");
        if (limit <= 0) throw new IllegalArgumentException("limit must be positive");
        if (period.toMillis() <= 0) throw new IllegalArgumentException("period must be at least 1 ms");
        if (algorithm == Algorithm.TOKEN_BUCKET && burst < 1) throw new IllegalArgumentException("burst must be at least 1");
    }

    public static Rule tokenBucket(String id, long limit, Duration period, long burst) {
        return new Rule(id, Algorithm.TOKEN_BUCKET, limit, period, burst);
    }

    public static Rule slidingWindow(String id, long limit, Duration period) {
        return new Rule(id, Algorithm.SLIDING_WINDOW, limit, period, limit);
    }

    /** The most a single request may cost: anything larger could never be allowed. */
    public long maxCost() {
        return algorithm == Algorithm.TOKEN_BUCKET ? burst : limit;
    }
}
