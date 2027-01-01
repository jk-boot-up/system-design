package com.jkbootup.proximity.places;

import java.time.Duration;
import java.util.function.BooleanSupplier;

/** Waits for something that happens soon, instead of sleeping for a guessed time. */
final class Until {
    private Until() {}

    static void await(Duration limit, BooleanSupplier until) throws InterruptedException {
        long end = System.nanoTime() + limit.toNanos();
        while (!until.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("not reached within " + limit);
            Thread.sleep(50);
        }
    }
}
