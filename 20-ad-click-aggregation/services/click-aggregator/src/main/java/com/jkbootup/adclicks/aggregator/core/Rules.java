package com.jkbootup.adclicks.aggregator.core;

/**
 * The limits that decide whether a click is billed.
 *
 * @param impressionTtlMs      a click this long after the ad was shown is not billed
 * @param fastestHumanMs       a click sooner than this after the ad was shown was made by a program
 * @param clicksPerDevice      billed clicks of one device on one ad in one minute
 * @param clicksPerAddress     billed clicks of one network address on one ad in one minute; high, because offices and phone networks share one
 * @param duplicateHorizonMin  how long an id is remembered
 */
public record Rules(long impressionTtlMs, long fastestHumanMs, int clicksPerDevice, int clicksPerAddress, int duplicateHorizonMin) {

    public static final Rules DEFAULT = new Rules(10 * 60_000L, 150, 3, 60, 14);

    /**
     * A token that is used again must be recognised for as long as it could still be billed. It can be billed while its event time is at most
     * one TTL after the impression and its window is open, that is until TTL + watermark delay + one window. Remembering ids for less would let
     * someone keep a token, wait, and be paid twice.
     */
    public Rules checkedFor(long watermarkDelayMs) {
        long needed = impressionTtlMs + watermarkDelayMs + PartitionAggregator.WINDOW_MS;
        if ((duplicateHorizonMin - 1) * 60_000L < needed) {
            throw new IllegalArgumentException("ids are remembered for " + duplicateHorizonMin + " min, but a token can be billed for "
                    + needed / 1000 + " s; the horizon needs one more minute than that");
        }
        return this;
    }

    /** How far back the log has to be read to rebuild the memory of the rules. */
    public long memoryMs() {
        return (duplicateHorizonMin + SeenClicks.SLACK_MINUTES + 1) * 60_000L;
    }
}
