package com.jkbootup.metrics.storage;

import java.time.Duration;
import java.util.List;

/**
 * How the store cuts and keeps time.
 *
 * @param block          the span of a fresh block; every resolution must divide it
 * @param levels         how many times three blocks are merged into one
 * @param retention      how long raw samples are kept
 * @param downsample     coarser copies, finest first, each with its own retention
 * @param retentionBytes upper limit for all raw blocks together, 0 for none: a full disk stops the store, old data does not
 */
public record StoreOptions(Duration block, int levels, Duration retention, List<Downsample> downsample, long retentionBytes, int maxSeries,
                           long walSegmentBytes) {

    public record Downsample(Duration resolution, Duration retention) {
    }

    public StoreOptions {
        for (Downsample d : downsample) {
            if (block.toMillis() % d.resolution().toMillis() != 0) throw new IllegalArgumentException(d.resolution() + " does not divide a block of " + block);
        }
    }

    public static StoreOptions defaults() {
        return new StoreOptions(Duration.ofHours(2), 2, Duration.ofDays(15),
                List.of(new Downsample(Duration.ofMinutes(5), Duration.ofDays(90)), new Downsample(Duration.ofHours(1), Duration.ofDays(730))),
                0, 1_000_000, 64 << 20);
    }

    public StoreOptions withBlock(Duration block, List<Downsample> downsample) {
        return new StoreOptions(block, levels, retention, downsample, retentionBytes, maxSeries, walSegmentBytes);
    }

    public StoreOptions withRetention(Duration retention, long retentionBytes) {
        return new StoreOptions(block, levels, retention, downsample, retentionBytes, maxSeries, walSegmentBytes);
    }

    public StoreOptions withMaxSeries(int maxSeries) {
        return new StoreOptions(block, levels, retention, downsample, retentionBytes, maxSeries, walSegmentBytes);
    }
}
