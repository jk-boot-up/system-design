package com.jkbootup.editor.core;

/** A token bucket: {@code perSecond} messages in the long run, {@code burst} at once. One per connection, used by one thread. */
public final class MessageBudget {
    private final double perMilli;
    private final double burst;
    private double tokens;
    private long last;

    public MessageBudget(double perSecond, double burst, long nowMillis) {
        this.perMilli = perSecond / 1000;
        this.burst = burst;
        this.tokens = burst;
        this.last = nowMillis;
    }

    public boolean take(long nowMillis) {
        tokens = Math.min(burst, tokens + Math.max(0, nowMillis - last) * perMilli);
        last = nowMillis;
        if (tokens < 1) return false;
        tokens--;
        return true;
    }
}
