package com.jkbootup.payment.service;

/** A refusal with a stable code; the API turns it into an RFC 9457 problem document. */
public class ApiException extends RuntimeException {
    private final int status;
    private final String code;
    public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    public int status() { return status; }
    public String code() { return code; }
}
