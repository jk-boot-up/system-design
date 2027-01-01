package com.jkbootup.locks.client;

/** A refusal by the lock service; {@code code} is the short code of the problem answer. */
public class LockException extends RuntimeException {
    private final String code;

    public LockException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
