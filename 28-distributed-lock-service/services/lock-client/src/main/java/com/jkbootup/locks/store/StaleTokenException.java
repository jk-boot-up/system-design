package com.jkbootup.locks.store;

/** Somebody with a newer token has been here: the lock that this token stands for is lost. Read again under a new lock; never just repeat the write. */
public final class StaleTokenException extends RuntimeException {
    public StaleTokenException(String item, long token) {
        super("token " + token + " is too old for " + item);
    }
}
