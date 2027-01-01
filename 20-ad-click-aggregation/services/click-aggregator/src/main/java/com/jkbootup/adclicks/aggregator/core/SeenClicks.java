package com.jkbootup.adclicks.aggregator.core;

import java.util.TreeMap;

/**
 * Remembers which clicks were already seen, for a limited time.
 *
 * <p>Whether a click is a duplicate must depend on the log alone, never on when memory was cleaned: after a crash the state is rebuilt by
 * reading the last minutes of the log again, and the rebuilt state has to give the same answers. So the rule is written in whole minutes of
 * the receive time: <em>a click is a duplicate if the same id appears earlier in the log, at most {@code horizonMinutes} away</em>. One set
 * per minute makes that rule exact, and makes forgetting cheap: a whole set is dropped at once.
 *
 * <p>Only a 64-bit fingerprint of the id is kept (about 20 bytes for each click with the free slots). Two different ids with the same
 * fingerprint would lose a click; with 7 million ids in memory that has a chance of 7e6 / 2^64, about 4e-13 for each click.
 */
public final class SeenClicks {
    /** Collectors have slightly different clocks, so minutes do not arrive in perfect order; a minute is kept a little longer than needed. */
    static final int SLACK_MINUTES = 1;

    private final int horizonMinutes;
    private final TreeMap<Long, LongCounter> minutes = new TreeMap<>();

    public SeenClicks(int horizonMinutes) {
        this.horizonMinutes = horizonMinutes;
    }

    /** Remembers the click and says whether it was new. */
    public boolean add(long fingerprint, long receivedAt) {
        long minute = Math.floorDiv(receivedAt, 60_000L);
        boolean seen = false;
        for (LongCounter ids : minutes.subMap(minute - horizonMinutes, true, minute + horizonMinutes, true).values()) {
            if (ids.get(fingerprint) > 0) {
                seen = true;
                break;
            }
        }
        minutes.computeIfAbsent(minute, _ -> new LongCounter(1024)).increment(fingerprint);
        minutes.headMap(minutes.lastKey() - horizonMinutes - SLACK_MINUTES).clear();
        return !seen;
    }

    public long size() {
        return minutes.values().stream().mapToLong(LongCounter::size).sum();
    }
}
