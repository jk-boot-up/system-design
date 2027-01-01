package com.jkbootup.exchange.gateway.api;

/** A refusal with a stable code that a program can act on. */
public final class ApiException extends RuntimeException {
    final int status;
    final String code;

    public ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }
}
