package com.jkbootup.leaderboard.core;

import java.util.ArrayList;
import java.util.List;

/**
 * A player's exact rank and the players around them, put together from one slice of every shard. The ranks simply add up: everybody ahead of me lives
 * in exactly one shard, so the sum over the shards counts each of them once.
 */
public record Neighbourhood(long rank, List<Standing> above, Standing self, List<Standing> below) {
    public static Neighbourhood of(Standing self, List<ShardSlice> slices, int radius) {
        long ahead = 0;
        List<Standing> above = new ArrayList<>(), below = new ArrayList<>();
        for (ShardSlice s : slices) {
            ahead += s.ahead();
            above.addAll(s.above());
            below.addAll(s.below());
        }
        above.sort(null);
        below.sort(null);
        return new Neighbourhood(ahead + 1, List.copyOf(above.subList(Math.max(0, above.size() - radius), above.size())), self,
                List.copyOf(below.subList(0, Math.min(radius, below.size()))));
    }
}
