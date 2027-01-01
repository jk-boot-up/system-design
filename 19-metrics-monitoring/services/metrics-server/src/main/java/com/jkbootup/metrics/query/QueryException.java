package com.jkbootup.metrics.query;

/** The query cannot be answered as written; the message is for the person who wrote it. */
public final class QueryException extends RuntimeException {
    public QueryException(String message) {
        super(message);
    }
}
