package com.jkbootup.ratelimiter.algo;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reference implementation and local fallback. The Redis scripts implement exactly the same arithmetic; the conformance suite runs
 * the same scenarios against both. State changes happen inside {@link ConcurrentHashMap#compute}, which is atomic per key.
 */
public final class InMemoryRateLimiter implements RateLimiter {
    private record State(long scaled, long lastMs, long window, long current, long previous) {}

    private final Clock clock;
    private final ConcurrentHashMap<String, State> states = new ConcurrentHashMap<>();

    public InMemoryRateLimiter(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Decision tryAcquire(Rule rule, String key, long cost) {
        if (cost < 1 || cost > rule.maxCost()) throw new IllegalArgumentException("cost must be between 1 and " + rule.maxCost());
        long now = clock.millis();
        Decision[] out = new Decision[1];
        states.compute(rule.id() + '\u0000' + key, (k, s) -> {
            return switch (rule.algorithm()) {
                case TOKEN_BUCKET -> tokenBucket(rule, s, now, cost, out);
                case SLIDING_WINDOW -> slidingWindow(rule, s, now, cost, out);
            };
        });
        return out[0];
    }

    /** Drops state that has fully recovered, so idle keys do not accumulate (Redis does this with TTLs). */
    public void evictIdle() {
        long now = clock.millis();
        states.entrySet().removeIf(e -> now - e.getValue().lastMs() > 3_600_000L);
    }

    public int size() {
        return states.size();
    }

    private static State tokenBucket(Rule rule, State s, long now, long cost, Decision[] out) {
        // Exact integer arithmetic, identical to lua/token_bucket.lua: tokens are scaled by the period in ms.
        long period = rule.period().toMillis();
        long limit = rule.limit();
        long capacity = rule.burst() * period;
        long scaled;
        if (s == null) {
            scaled = capacity;
        } else {
            long elapsed = Math.max(0, now - s.lastMs());
            elapsed = Math.min(elapsed, ceilDiv(capacity, limit));
            scaled = Math.min(capacity, s.scaled() + elapsed * limit);
        }
        long need = cost * period;
        boolean allowed = scaled >= need;
        long retryMs = 0;
        if (allowed) scaled -= need; else retryMs = ceilDiv(need - scaled, limit);
        long resetMs = ceilDiv(capacity - scaled, limit);
        out[0] = new Decision(allowed, limit, scaled / period, Duration.ofMillis(retryMs), Duration.ofMillis(resetMs));
        return new State(scaled, now, 0, 0, 0);
    }

    private static long ceilDiv(long a, long b) {
        return Math.floorDiv(a + b - 1, b);
    }

    private static State slidingWindow(Rule rule, State s, long now, long cost, Decision[] out) {
        long windowMs = rule.period().toMillis();
        long idx = Math.floorDiv(now, windowMs);
        long current = 0, previous = 0;
        if (s != null) {
            if (s.window() == idx) { current = s.current(); previous = s.previous(); }
            else if (s.window() == idx - 1) { previous = s.current(); }
        }
        double fraction = (double) Math.floorMod(now, windowMs) / windowMs;
        double estimate = previous * (1 - fraction) + current;
        boolean allowed = estimate + cost <= rule.limit();
        if (allowed) current += cost;
        double used = estimate + (allowed ? cost : 0);
        long remaining = Math.max(0, (long) Math.floor(rule.limit() - used));
        long untilNextWindow = windowMs - Math.floorMod(now, windowMs);
        out[0] = new Decision(allowed, rule.limit(), remaining, Duration.ofMillis(allowed ? 0 : untilNextWindow), Duration.ofMillis(untilNextWindow));
        return new State(0, now, idx, current, previous);
    }
}
