package com.jkbootup.queue.net;

/** An error that has a code on the wire. */
public class QueueException extends RuntimeException {
    public final ErrorCode code;

    public QueueException(ErrorCode code, String message) {
        super(code + ": " + message);
        this.code = code;
    }
}
