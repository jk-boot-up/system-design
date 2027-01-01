package com.jkbootup.queue.log;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

public final class ManualClock extends Clock {
    public volatile long now = 1_700_000_000_000L;

    @Override public long millis() { return now; }
    @Override public Instant instant() { return Instant.ofEpochMilli(now); }
    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return this; }
}
