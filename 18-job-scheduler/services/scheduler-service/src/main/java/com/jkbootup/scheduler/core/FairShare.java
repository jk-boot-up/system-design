package com.jkbootup.scheduler.core;

/**
 * How many shards a node should hold. Every node computes this alone from the number of live nodes; there is no coordinator that hands shards out.
 *
 * <p>Rounding up means the targets cover all shards even while nodes disagree about who is alive. The leases decide who really owns a shard; this
 * number only says when to stop asking for more and when to give some back.
 */
public final class FairShare {
    private FairShare() {}

    public static int target(int shards, int liveNodes) { return Math.ceilDiv(shards, Math.max(1, liveNodes)); }

    /** Positive: try to take that many. Negative: give that many back. */
    public static int change(int owned, int shards, int liveNodes) { return target(shards, liveNodes) - owned; }
}
