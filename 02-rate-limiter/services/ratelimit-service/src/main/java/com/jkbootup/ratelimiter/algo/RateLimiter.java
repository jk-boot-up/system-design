package com.jkbootup.ratelimiter.algo;

/** Atomically decides whether {@code cost} units may be taken from {@code key} under {@code rule}, and takes them if so. */
public interface RateLimiter {
    Decision tryAcquire(Rule rule, String key, long cost);
}
