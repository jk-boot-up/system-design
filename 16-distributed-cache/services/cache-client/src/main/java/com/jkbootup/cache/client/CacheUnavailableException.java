package com.jkbootup.cache.client;

/** The cache could not answer in time. Never a reason to fail the user's request: the database still has the data. */
public class CacheUnavailableException extends RuntimeException {
    public CacheUnavailableException(String message, Throwable cause) {
        super(message, cause, false, false);      // no stack trace: it is thrown thousands of times per second while a node is down
    }
}
