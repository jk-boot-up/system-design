package com.jkbootup.scheduler.core;

public enum TaskState {
    /** Waits for other tasks of the run. */
    BLOCKED,
    /** May be claimed once its time has come; a task between two attempts is here too. */
    READY,
    RUNNING, SUCCEEDED, FAILED,
    /** Will never run, because a task it depends on failed for good. */
    UPSTREAM_FAILED,
    CANCELLED;

    public boolean terminal() { return this != BLOCKED && this != READY && this != RUNNING; }
}
