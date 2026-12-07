package com.jkbootup.notify.core;

import java.time.Duration;
import java.util.random.RandomGenerator;

/**
 * Exponential backoff with full jitter: the delay before retry {@code n} is uniform in [0, min(cap, base · 2^(n-1))]. Jitter spreads
 * retries so a provider outage does not end in a synchronised stampede when it recovers (AWS Architecture Blog, "Exponential Backoff And Jitter").
 */
public final class Backoff {
    private Backoff() {}

    public static Duration ceiling(int attempt, Duration base, Duration cap) {
        long shift = Math.min(Math.max(attempt - 1, 0), 30);
        long millis = base.toMillis() << shift;
        return millis <= 0 || millis > cap.toMillis() ? cap : Duration.ofMillis(millis);
    }

    public static Duration delay(int attempt, Duration base, Duration cap, RandomGenerator random) {
        long ceiling = ceiling(attempt, base, cap).toMillis();
        return Duration.ofMillis(ceiling <= 0 ? 0 : random.nextLong(ceiling + 1));
    }
}
