package com.jkbootup.ratelimiter.decision;

/** The shared store cannot answer and the rule is fail-closed (maps to 503). */
public class StoreUnavailableException extends RuntimeException {
    public StoreUnavailableException(Throwable cause) {
        super("the rate-limit store is unavailable", cause);
    }
}
