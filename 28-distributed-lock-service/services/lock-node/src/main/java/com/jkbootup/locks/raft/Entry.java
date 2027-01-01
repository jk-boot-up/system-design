package com.jkbootup.locks.raft;

/** One line of the replicated log. An empty command is the marker that a new leader writes at the start of its term. */
public record Entry(long index, long term, byte[] command) {
    public static final byte[] NOTHING = new byte[0];

    public boolean isMarker() {
        return command.length == 0;
    }
}
