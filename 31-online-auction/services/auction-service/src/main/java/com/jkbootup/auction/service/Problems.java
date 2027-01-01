package com.jkbootup.auction.service;

import org.springframework.http.HttpStatus;

/** Failures with a stable code. They become RFC 9457 problem details at the edge. */
public final class Problems {
    private Problems() { }

    public static final class Problem extends RuntimeException {
        public final HttpStatus status;
        public final String code;
        public final boolean retry;

        Problem(HttpStatus status, String code, String detail, boolean retry) {
            super(detail, null, false, false);
            this.status = status;
            this.code = code;
            this.retry = retry;
        }

        Problem copy() { return new Problem(status, code, getMessage(), retry); }
    }

    public static Problem noAuction(long id) { return new Problem(HttpStatus.NOT_FOUND, "NO_SUCH_AUCTION", "There is no auction " + id + ".", false); }

    public static Problem keyReused() {
        return new Problem(HttpStatus.UNPROCESSABLE_CONTENT, "KEY_REUSED", "This Idempotency-Key was used for a different request.", false);
    }

    public static Problem busy(String detail) { return new Problem(HttpStatus.SERVICE_UNAVAILABLE, "BUSY", detail, true); }

    /** The honest answer when the commit may or may not have happened. The key makes the retry safe. */
    public static Problem unknownOutcome() {
        return new Problem(HttpStatus.SERVICE_UNAVAILABLE, "OUTCOME_UNKNOWN",
            "The bid may or may not have been recorded. Send it again with the same Idempotency-Key.", true);
    }

    public static Problem invalid(String detail) { return new Problem(HttpStatus.BAD_REQUEST, "INVALID", detail, false); }

    public static Problem conflict(String code, String detail) { return new Problem(HttpStatus.CONFLICT, code, detail, false); }

    public static Problem forbidden(String detail) { return new Problem(HttpStatus.FORBIDDEN, "FORBIDDEN", detail, false); }

    public static Problem unauthorized() { return new Problem(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "A valid bearer token is needed.", false); }
}
