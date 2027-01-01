package com.jkbootup.cache.client;

import java.util.function.LongSupplier;

/**
 * Stops asking a node that does not answer. Without it every request would wait for the full timeout until the cluster has moved on,
 * and the threads that wait would be the real outage. After the pause one caller tries again; the others keep going to the database.
 */
public final class CircuitBreaker {
    private final int failuresToOpen;
    private final long openMillis;
    private final LongSupplier clock;
    private int failures;
    private long openUntil;
    private boolean probing;

    public CircuitBreaker(int failuresToOpen, long openMillis, LongSupplier millis) {
        this.failuresToOpen = failuresToOpen;
        this.openMillis = openMillis;
        this.clock = millis;
    }

    public synchronized boolean allow() {
        if (failures < failuresToOpen) return true;
        if (clock.getAsLong() < openUntil || probing) return false;
        probing = true;
        return true;
    }

    public synchronized void succeeded() {
        failures = 0;
        probing = false;
    }

    public synchronized void failed() {
        failures++;
        probing = false;
        if (failures >= failuresToOpen) openUntil = clock.getAsLong() + openMillis;
    }

    public synchronized boolean isOpen() {
        return failures >= failuresToOpen;
    }
}
