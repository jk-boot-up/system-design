package com.jkbootup.ratelimiter.rules;

/** What a rule does when the shared store cannot answer (ADR 0004). */
public enum FailurePolicy {
    /** Keep serving with a conservative per-instance local limit. Default: the limiter must not take the product down. */
    OPEN,
    /** Refuse (503). For rules that guard against abuse where leniency is the risk (login, one-time codes). */
    CLOSED
}
