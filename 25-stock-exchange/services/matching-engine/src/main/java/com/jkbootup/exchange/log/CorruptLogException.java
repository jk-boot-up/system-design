package com.jkbootup.exchange.log;

/** The history on this disk cannot be trusted. The node must stop: an exchange that guesses its own past is worse than one that is closed. */
public final class CorruptLogException extends RuntimeException {
    public CorruptLogException(String message) {
        super(message);
    }
}
