package com.jkbootup.urlshortener.url.link;

/** A domain error with its HTTP status and a stable machine-readable code (see the API catalogue). */
public class ApiException extends RuntimeException {
    private final int status;
    private final String code;

    public ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int status() { return status; }
    public String code() { return code; }
}
