package com.jkbootup.scheduler.core;

import java.util.UUID;

/** A job belongs to one shard for life. The number of shards is fixed at the start; changing it means moving jobs. */
public final class Shards {
    public static final int COUNT = 64;

    private Shards() {}

    /** The random bits of the id, mixed once more, so that neither the time in the id nor a poor generator can crowd one shard. */
    public static int of(UUID jobId) {
        long h = jobId.getMostSignificantBits() ^ jobId.getLeastSignificantBits();
        h = (h ^ h >>> 33) * 0xff51afd7ed558ccdL;
        return (int) ((h ^ h >>> 33) & COUNT - 1);
    }

    /** A fixed delay per job inside its spread window, so that ten thousand "0 0 * * *" jobs do not start in the same second. */
    public static long spreadMillis(UUID jobId, long windowMillis) {
        return windowMillis <= 0 ? 0 : Math.floorMod(jobId.getLeastSignificantBits() * 0x9E3779B97F4A7C15L >>> 1, windowMillis);
    }
}
