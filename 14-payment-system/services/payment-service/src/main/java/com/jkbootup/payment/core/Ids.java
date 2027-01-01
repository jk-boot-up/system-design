package com.jkbootup.payment.core;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.random.RandomGenerator;

/**
 * UUID version 7: milliseconds in front, then a counter, random bits behind. New rows land at the right end of the index instead of all over it, and
 * ids from one node grow strictly, also within a millisecond: "ORDER BY id" is the order in which the operations of a payment were written.
 */
public final class Ids {
    private final Clock clock;
    private final RandomGenerator random;
    private final AtomicLong last = new AtomicLong();          // 48 bits of time and 12 bits of counter

    public Ids(Clock clock, RandomGenerator random) { this.clock = clock; this.random = random; }

    public UUID next() {
        long now = (clock.millis() & 0xFFFF_FFFF_FFFFL) << 12;
        // More than 4096 in a millisecond, or a clock that went back: count on, and borrow from the next millisecond.
        long tick = last.updateAndGet(before -> Math.max(before + 1, now));
        long high = (tick >>> 12) << 16 | 0x7000L | tick & 0x0FFFL;
        long low = random.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL | 0x8000_0000_0000_0000L;
        return new UUID(high, low);
    }
}
