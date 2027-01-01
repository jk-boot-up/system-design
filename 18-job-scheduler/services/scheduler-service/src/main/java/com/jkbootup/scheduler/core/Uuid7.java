package com.jkbootup.scheduler.core;

import java.util.UUID;
import java.util.random.RandomGenerator;

/** Identifiers that grow with time (UUID version 7), so new rows go to the end of the index instead of random pages all over it. */
public final class Uuid7 {
    private Uuid7() {}

    public static UUID next(long epochMillis, RandomGenerator random) {
        long high = epochMillis << 16 | 0x7000L | random.nextInt(1 << 12);
        long low = 0x8000000000000000L | random.nextLong() >>> 2;
        return new UUID(high, low);
    }
}
