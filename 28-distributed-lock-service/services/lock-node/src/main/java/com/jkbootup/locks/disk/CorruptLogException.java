package com.jkbootup.locks.disk;

/** The disk lost or changed something this node had promised to remember. It must not take part until somebody has looked at it. */
public final class CorruptLogException extends RuntimeException {
    public CorruptLogException(String message) {
        super(message);
    }
}
