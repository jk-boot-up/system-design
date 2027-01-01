package com.jkbootup.adclicks.aggregator.core;

import java.util.TreeMap;

/**
 * Counts how often a key was seen in each minute of the receive time. Like {@link SeenClicks} the answer depends only on the log: a count
 * starts at zero with each minute, so reading the log from the start of a minute gives the same counts again.
 */
final class MinuteCap {
    private final int keepMinutes;
    private final TreeMap<Long, LongCounter> minutes = new TreeMap<>();

    MinuteCap(int keepMinutes) {
        this.keepMinutes = keepMinutes;
    }

    int increment(long key, long receivedAt) {
        long minute = Math.floorDiv(receivedAt, 60_000L);
        int count = minutes.computeIfAbsent(minute, _ -> new LongCounter(1024)).increment(key);
        minutes.headMap(minutes.lastKey() - keepMinutes).clear();
        return count;
    }
}
