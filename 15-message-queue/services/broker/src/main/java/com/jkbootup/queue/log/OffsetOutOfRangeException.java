package com.jkbootup.queue.log;

public class OffsetOutOfRangeException extends RuntimeException {
    public OffsetOutOfRangeException(long offset, long start, long end) {
        super("offset " + offset + " is outside [" + start + ", " + end + "]");
    }
}
