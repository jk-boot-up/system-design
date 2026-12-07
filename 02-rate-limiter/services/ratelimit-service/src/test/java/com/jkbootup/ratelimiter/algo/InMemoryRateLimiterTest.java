package com.jkbootup.ratelimiter.algo;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

class InMemoryRateLimiterTest extends RateLimiterConformance {
    private final RateLimiter limiter = new InMemoryRateLimiter(new Clock() {
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId z) { return this; }
        public Instant instant() { return Instant.ofEpochMilli(nowMs.get()); }
    });

    @Override
    protected RateLimiter limiter() {
        return limiter;
    }
}
