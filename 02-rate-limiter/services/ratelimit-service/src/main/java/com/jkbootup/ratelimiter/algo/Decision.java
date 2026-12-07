package com.jkbootup.ratelimiter.algo;

import java.time.Duration;

/** {@code retryAfter} is zero when allowed. {@code resetAfter} is the time until the limit is fully restored. */
public record Decision(boolean allowed, long limit, long remaining, Duration retryAfter, Duration resetAfter) {}
