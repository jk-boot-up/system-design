package com.jkbootup.kvstore.core;

/** Fewer replicas answered than the quorum needs. The operation may still have been applied on some of them. */
public class QuorumNotReachedException extends RuntimeException {
    private final int acks;
    private final int needed;

    public QuorumNotReachedException(String operation, int acks, int needed) {
        super(operation + ": " + acks + " replicas answered, " + needed + " needed");
        this.acks = acks;
        this.needed = needed;
    }

    public int acks() { return acks; }
    public int needed() { return needed; }
}
