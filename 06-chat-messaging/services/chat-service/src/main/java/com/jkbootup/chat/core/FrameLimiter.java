package com.jkbootup.chat.core;

/** A token bucket for one connection's inbound frames (a runaway or malicious client cannot flood a conversation). Not thread-safe by design: a socket's frames arrive serially. */
public final class FrameLimiter {
    private final double ratePerSecond;
    private final double burst;
    private double tokens;
    private long lastNanos;

    public FrameLimiter(double ratePerSecond, double burst, long nowNanos) {
        this.ratePerSecond = ratePerSecond;
        this.burst = burst;
        this.tokens = burst;
        this.lastNanos = nowNanos;
    }

    public boolean tryAcquire(long nowNanos) {
        tokens = Math.min(burst, tokens + (nowNanos - lastNanos) / 1e9 * ratePerSecond);
        lastNanos = nowNanos;
        if (tokens < 1) return false;
        tokens -= 1;
        return true;
    }
}
