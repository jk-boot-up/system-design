package com.jkbootup.ids;

import com.jkbootup.ids.core.IdClock;

/** The system clock plus an offset. The offset is zero, unless the laboratory switch is on and somebody moves it to see what a wrong clock does. */
public final class LabClock implements IdClock {
    private volatile long offsetMs;

    @Override
    public long millis() {
        return System.currentTimeMillis() + offsetMs;
    }

    public void offset(long ms) {
        offsetMs = ms;
    }

    public long offset() {
        return offsetMs;
    }
}
