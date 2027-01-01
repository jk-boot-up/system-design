package com.jkbootup.hotel;

import java.util.Map;

/** A refusal the caller can act on: an HTTP status, a stable code for programs, and a sentence for people. */
public final class ApiException extends RuntimeException {
    public final int status;
    public final String code;
    public final transient Map<String, Object> extra;

    public ApiException(int status, String code, String message) { this(status, code, message, Map.of()); }

    public ApiException(int status, String code, String message, Map<String, Object> extra) {
        super(message, null, false, false);
        this.status = status;
        this.code = code;
        this.extra = extra;
    }
}
