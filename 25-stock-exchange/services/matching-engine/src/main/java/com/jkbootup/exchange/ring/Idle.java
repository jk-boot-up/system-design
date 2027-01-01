package com.jkbootup.exchange.ring;

import java.util.concurrent.locks.LockSupport;

/**
 * What a thread does when it finds no work. Spinning answers in nanoseconds and burns a whole core; sleeping is kind to the machine and
 * costs tens of microseconds. An exchange with its own servers spins. On a laptop that other programs share, backing off is the right default.
 */
public final class Idle {
    private final boolean spin;
    private int misses;

    public Idle(boolean spin) {
        this.spin = spin;
    }

    public void idle(boolean worked) {
        if (worked) {
            misses = 0;
        } else if (spin || misses < 200) {
            misses++;
            Thread.onSpinWait();
        } else if (misses < 210) {
            misses++;
            Thread.yield();
        } else {
            LockSupport.parkNanos(20_000);
        }
    }
}
