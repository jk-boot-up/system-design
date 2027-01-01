package com.jkbootup.adclicks.collector.core;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How many partitions each hot ad is spread over. The aggregator decides; this copy is only read. The look-up uses the time the impression was
 * issued, so all copies of a click take the same way even if they come through different collectors, before and after a change.
 */
public final class SplitTable {
    public record Version(long from, int splits) {}

    public record AdSplit(String adId, List<Version> versions) {}

    private final Map<String, List<Version>> ads = new ConcurrentHashMap<>();

    public void put(AdSplit split) {
        ads.put(split.adId(), List.copyOf(split.versions()));
    }

    public int splits(String adId, long issuedAt) {
        int splits = 1;
        for (Version v : ads.getOrDefault(adId, List.of())) if (v.from() <= issuedAt) splits = v.splits();
        return splits;
    }
}
