package com.jkbootup.adclicks.aggregator.core;

import java.util.List;
import java.util.Map;

/**
 * Everything one partition has to save, as one unit: the counts since the last checkpoint and the place in the log they reach. The two are
 * written in one database transaction; that, and nothing else, makes each click count exactly once.
 *
 * @param expectedOffset where the previous checkpoint ended; the store refuses the write if it does not match
 * @param nextOffset     the first record that is not in these counts
 */
public record Checkpoint(int partition, long epoch, long expectedOffset, long nextOffset, long watermark, long maxReceivedAt,
                         Map<AdMinute, Tally> valid, Map<Rejection, Long> rejected, List<Poison> poison) {

    public record AdMinute(long windowStart, String adId) {}

    public record Tally(long clicks, long spendMicros) {
        Tally plus(long price) {
            return new Tally(clicks + 1, spendMicros + price);
        }
    }

    public record Rejection(long windowStart, String adId, Verdict verdict) {}

    /** A record that cannot be read. It is kept for a person to look at and must not stop the partition. */
    public record Poison(long offset, String error, byte[] payload) {}

    public boolean isEmpty() {
        return valid.isEmpty() && rejected.isEmpty() && poison.isEmpty();
    }

    public long clicks() {
        return valid.values().stream().mapToLong(Tally::clicks).sum();
    }
}
