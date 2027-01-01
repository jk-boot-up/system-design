package com.jkbootup.ids.core;

/** The generator prefers no identifier to a possibly duplicate one. The reason tells the caller whether waiting helps. */
public final class IdRefusedException extends RuntimeException {
    public enum Reason {
        /** The clock is behind the last identifier by more than the drift budget. */
        CLOCK_BEHIND,
        /** The time of the identifier would lie at or after the end of the reserved window. */
        WINDOW_ENDED,
        /** This process holds no worker number at the moment. */
        NO_WORKER,
        /** The database cannot hand out a new range and the local ones are used up. */
        NO_RANGE
    }

    private final Reason reason;
    private final long retryAfterMs;

    public IdRefusedException(Reason reason, long retryAfterMs, String message) {
        super(message, null, false, false);     // thrown on the hot path during an outage: no stack trace
        this.reason = reason;
        this.retryAfterMs = Math.max(1, retryAfterMs);
    }

    public Reason reason() {
        return reason;
    }

    public long retryAfterMs() {
        return retryAfterMs;
    }
}
