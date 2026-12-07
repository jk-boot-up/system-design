package com.jkbootup.ratelimiter.api;

public record DecisionResponse(boolean allowed, long limit, long remaining, long retryAfterMs, long resetAfterMs, boolean degraded) {}
