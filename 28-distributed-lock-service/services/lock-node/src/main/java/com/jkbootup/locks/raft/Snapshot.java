package com.jkbootup.locks.raft;

/** The whole state after applying every entry up to and including {@code lastIndex}. */
public record Snapshot(long lastIndex, long lastTerm, byte[] state) {
    public static final Snapshot EMPTY = new Snapshot(0, 0, new byte[0]);
}
