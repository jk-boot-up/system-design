package com.jkbootup.queue.log;

/** The disk refused. A broker that sees one stops: a node that is down is handled by the others, a node that lies about its data is not. */
public class StorageException extends RuntimeException {
    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
