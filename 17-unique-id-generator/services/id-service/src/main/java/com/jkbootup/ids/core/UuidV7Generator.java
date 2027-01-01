package com.jkbootup.ids.core;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.random.RandomGenerator;

/**
 * UUID version 7 (RFC 9562): 48 bits of Unix milliseconds, then here a 12-bit counter, then 62 random bits.
 *
 * <pre>
 *   48 bits: milliseconds | 0111 | 12 bits: counter | 10 | 62 bits: random
 * </pre>
 *
 * The counter keeps the order inside one process and one millisecond; the 62 random bits keep two processes apart without any coordination.
 * The counter begins at a random place in its lower half, so at least 2048 values are left before it carries into the time.
 */
public final class UuidV7Generator {
    private static final int COUNTER_BITS = 12;

    private final IdClock clock;
    private final RandomGenerator random;
    private final AtomicLong last = new AtomicLong();       // milliseconds << 12 | counter

    /** @param random must be cryptographically strong when the ids must not be guessable */
    public UuidV7Generator(IdClock clock, RandomGenerator random) {
        this.clock = clock;
        this.random = random;
    }

    public UUID next() {
        return next(1)[0];
    }

    public UUID[] next(int count) {
        if (count < 1) throw new IllegalArgumentException("count must be positive");
        byte[] noise = new byte[count * 8 + 2];             // one call for the whole batch: a strong source is slow per call, not per byte
        random.nextBytes(noise);
        long seed = ((noise[count * 8] & 0xFF) << 8 | noise[count * 8 + 1] & 0xFF) & 0x7FF;
        long now = clock.millis() << COUNTER_BITS | seed;
        // The clock may go back: then the counter goes on after the last value. There is no limit here, because the random bits, not the time,
        // carry uniqueness; the price of a large step back is only a timestamp that is too late.
        long first = last.updateAndGet(prev -> Math.max(prev + 1, now) + count - 1) - count + 1;
        UUID[] ids = new UUID[count];
        for (int i = 0; i < count; i++) {
            long tick = first + i;
            long high = tick >>> COUNTER_BITS << 16 | 0x7000 | tick & 0xFFF;
            long bits = 0;
            for (int b = 0; b < 8; b++) bits = bits << 8 | noise[i * 8 + b] & 0xFF;
            ids[i] = new UUID(high, bits >>> 2 | 1L << 63);
        }
        return ids;
    }

    public static long millisOf(UUID id) {
        if (id.version() != 7) throw new IllegalArgumentException("not a version 7 UUID: " + id);
        return id.getMostSignificantBits() >>> 16;
    }
}
