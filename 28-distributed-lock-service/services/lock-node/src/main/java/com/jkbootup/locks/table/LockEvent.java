package com.jkbootup.locks.table;

/** Something a watcher may want to know. Numbers have no gaps and are the same on every node, so a watcher can continue at another node. */
public record LockEvent(long number, Type type, String lock, String session, String owner, long request, long token) {
    public enum Type { GRANTED, QUEUED, RELEASED, LEASE_EXPIRED, WAIT_ENDED }
}
