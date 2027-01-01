package com.jkbootup.adclicks.aggregator.core;

/**
 * Which partition a click belongs to. An ad has a home partition; a split ad uses the partitions after it as well, chosen by the
 * <em>device</em>. All clicks of one device on one ad stay together, so the limit per device works for split ads too.
 */
public final class Routing {
    private Routing() {}

    public static int home(String adId, int partitions) {
        return (int) Long.remainderUnsigned(Hash64.of(adId), partitions);
    }

    public static int partition(String adId, String device, int splits, int partitions) {
        int part = splits <= 1 ? 0 : (int) Long.remainderUnsigned(Hash64.of(device), splits);
        return (home(adId, partitions) + part) % partitions;
    }
}
