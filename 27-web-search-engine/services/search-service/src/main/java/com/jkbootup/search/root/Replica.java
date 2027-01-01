package com.jkbootup.search.root;

import java.util.Arrays;

/** What the root knows about one leaf: how fast it has been, how many calls are open, and whether it failed lately. */
final class Replica {
    private static final int WINDOW = 256, ENOUGH = 20, FAILURES_TO_OPEN = 3;
    private static final double WEIGHT = 0.2, FORGET_NANOS = 10e9;
    private static final long OPEN_NANOS = 2_000_000_000L;

    final String address;
    final int shard;
    private final long[] window = new long[WINDOW];
    private int seen, inFlight, failures;
    private double average;
    private long averageAt, closedAgainAt, p95;
    private boolean open;

    Replica(String address) { this(address, 0); }
    Replica(String address, int shard) { this.address = address; this.shard = shard; }

    synchronized void begin() { inFlight++; }

    synchronized void succeeded(long nanos, long now) { inFlight--; failures = 0; open = false; record(nanos, now); }

    synchronized void failed(long now) {
        inFlight--;
        if (++failures >= FAILURES_TO_OPEN) { open = true; closedAgainAt = now + OPEN_NANOS; }
    }

    /** No answer before the deadline: slow for the choice of the next copy, and a failure for the circuit breaker. */
    synchronized void timedOut(long nanos, long now) { record(nanos, now); failed(now); }

    /**
     * We stopped waiting. The time so far is a lower limit of the true one: worth noting when it is already slower than usual, and misleading when it is
     * not. A hedge that is cancelled after one millisecond did not answer in one millisecond.
     */
    synchronized void abandoned(long nanos, long now) {
        inFlight--;
        if (nanos > average) record(nanos, now);
    }

    private void record(long nanos, long now) {
        average = seen == 0 ? nanos : average * (1 - WEIGHT) + nanos * WEIGHT;
        averageAt = now;
        window[seen++ % WINDOW] = nanos;
        if (seen == ENOUGH || seen % 32 == 0) {
            long[] sorted = Arrays.copyOf(window, Math.min(seen, WINDOW));
            Arrays.sort(sorted);
            p95 = sorted[(int) (sorted.length * 0.95)];
        }
    }

    /**
     * Expected cost of one more call: lower is better. The remembered slowness fades within seconds, so a copy that was slow is tried again now and then and
     * can win its share back.
     */
    synchronized double cost(long now) {
        double faded = average * Math.exp(-(now - averageAt) / FORGET_NANOS);
        return (faded + 100_000) * (inFlight + 1);
    }

    /** Failed several times in a row and still in its pause: calls should go elsewhere. */
    synchronized boolean avoid(long now) { return open && now < closedAgainAt; }

    /** The pause is over: exactly one caller gets true and must really call; the others keep away until it is known how that went. */
    synchronized boolean claimTrial(long now) {
        if (!open || now < closedAgainAt) return false;
        closedAgainAt = now + OPEN_NANOS;
        return true;
    }

    /** 95 of 100 answers were at least this fast, or -1 while there are too few of them. */
    synchronized long p95() { return seen < ENOUGH ? -1 : p95; }
    synchronized int inFlight() { return inFlight; }
    synchronized boolean isOpen() { return open; }
}
