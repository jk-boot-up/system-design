package com.jkbootup.adclicks.aggregator.core;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How many partitions each hot ad is spread over, and since when.
 *
 * <p>The number is looked up with the time the <em>impression was issued</em>, not with the time now. All copies of a click carry the same
 * impression, so they all go to the same partition, even when the ad was split between the copies or when they came through two collectors.
 * That is what lets each partition find duplicates alone.
 */
public final class SplitTable {
    public record Version(long from, int splits) {}

    /** The whole recent history of one ad: a reader that sees only the newest message still knows how older impressions are routed. */
    public record AdSplit(String adId, List<Version> versions) {
        public AdSplit {
            versions = List.copyOf(versions);
        }

        public int splitsAt(long issuedAt) {
            int splits = 1;
            for (Version v : versions) if (v.from() <= issuedAt) splits = v.splits();
            return splits;
        }

        public int newest() {
            return versions.isEmpty() ? 1 : versions.getLast().splits();
        }
    }

    private final Map<String, AdSplit> ads = new HashMap<>();

    public void put(AdSplit split) {
        ads.put(split.adId(), split);
    }

    public AdSplit get(String adId) {
        return ads.getOrDefault(adId, new AdSplit(adId, List.of()));
    }

    public List<AdSplit> all() {
        return List.copyOf(ads.values());
    }
}
