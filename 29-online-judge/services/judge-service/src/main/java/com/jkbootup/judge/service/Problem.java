package com.jkbootup.judge.service;

/** A refusal with a reason that the caller can act on. Becomes an RFC 9457 problem document. */
public final class Problem extends RuntimeException {
    private final int status;
    private final String code;

    public Problem(int status, String code, String detail) {
        super(detail);
        this.status = status;
        this.code = code;
    }

    public int status() { return status; }
    public String code() { return code; }
    public static Problem notFound(String what) { return new Problem(404, "not-found", what + " does not exist or is not yours."); }
}
