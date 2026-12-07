package com.jkbootup.ratelimiter.decision;

import com.jkbootup.ratelimiter.algo.Decision;

/** {@code degraded}: answered by the local fallback, not the shared store. */
public record Outcome(Decision decision, boolean degraded) {}
