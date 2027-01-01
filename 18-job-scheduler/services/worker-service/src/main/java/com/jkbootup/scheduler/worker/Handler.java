package com.jkbootup.scheduler.worker;

/** The work itself. Runs on its own virtual thread and is interrupted when the time is up or the lease is lost. */
@FunctionalInterface
public interface Handler {
    void run(Task task) throws Exception;

    /** Trying again cannot help: a bad payload, a customer that does not exist. */
    final class Permanent extends Exception {
        public Permanent(String message) { super(message); }
    }
}
