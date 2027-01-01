package com.jkbootup.scheduler.worker;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The three calls of the worker protocol. An interface, so that tests can play a scheduler that fails in the middle. */
public interface Scheduler {
    record Claim(long leaseMs, List<Task> tasks) {}
    enum Outcome { SUCCEEDED, FAILED, FAILED_FOR_GOOD, RELEASED }

    Claim claim(int max, int waitMs) throws IOException, InterruptedException;

    /** @return the tasks that are still ours */
    Set<UUID> heartbeat(List<Task> held) throws IOException, InterruptedException;

    /** @return false when the attempt was already over: somebody else has the task now */
    boolean end(Task task, Outcome outcome, String error) throws IOException, InterruptedException;
}
