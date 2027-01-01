package com.jkbootup.leaderboard.core;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * A small picture of a whole board, from which the rank of any key can be estimated in memory, without asking a shard.
 *
 * <p>From every shard we keep the keys at places 0, 1, 2, ... and then at places that grow by a factor of (1 + epsilon). A key that falls between two kept
 * places p and q has between p + 1 and q players ahead of it in that shard. We answer the middle, so the error is at most (q - p - 1) / 2, which is at most
 * epsilon / 2 of the true position. Errors of this kind add up without growing: the sum over the shards is also within epsilon / 2.
 *
 * <p>Places that grow by a factor instead of evenly spaced ones, because people care about relative error: being told 512 instead of 507 is wrong enough
 * to notice, 512,000 instead of 507,000 is not. The price is a few hundred numbers per shard, however long the board is.
 */
public record RankSummary(List<Sample> shards, Instant takenAt) {

    /** @param places the kept places, ascending, starting with 0 and ending with size - 1; @param keys the keys found there, descending */
    public record Sample(long size, long[] places, long[] keys) {
        double ahead(long key) {
            if (size == 0) return 0;
            int lo = 0, hi = keys.length;                  // the number of kept keys that are strictly better
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (keys[mid] > key) lo = mid + 1; else hi = mid;
            }
            if (lo == 0) return 0;
            if (lo == keys.length) return size;
            return (places[lo - 1] + 1 + places[lo]) / 2.0;
        }
    }

    public long size() { return shards.stream().mapToLong(Sample::size).sum(); }

    public long estimateRank(long key) {
        double ahead = 0;
        for (Sample s : shards) ahead += s.ahead(key);
        return 1 + Math.round(ahead);
    }

    /** The places to keep for a shard of this size. */
    public static long[] places(long size, double epsilon) {
        if (epsilon <= 0 || epsilon >= 1) throw new IllegalArgumentException("epsilon must be between 0 and 1");
        long[] out = new long[64];
        int n = 0;
        for (long p = 0; p < size; p = Math.max(p + 1, (long) (p * (1 + epsilon)))) {
            if (n == out.length) out = Arrays.copyOf(out, n * 2);
            out[n++] = p;
        }
        if (n > 0 && out[n - 1] != size - 1) {             // the last place closes the list, so the tail is bounded too
            if (n == out.length) out = Arrays.copyOf(out, n + 1);
            out[n++] = size - 1;
        }
        return Arrays.copyOf(out, n);
    }
}
