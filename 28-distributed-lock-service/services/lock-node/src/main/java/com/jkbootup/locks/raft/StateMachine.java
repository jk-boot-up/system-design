package com.jkbootup.locks.raft;

/** Must be deterministic: the same commands in the same order give the same state and the same results on every node. */
public interface StateMachine {
    Object apply(long index, byte[] command);

    byte[] snapshot();

    void restore(byte[] state);
}
