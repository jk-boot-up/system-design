package com.jkbootup.leaderboard.core;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Merges the sorted heads of all shards into one sorted list. Asking every shard for its own best K is enough: a player among the best K overall
 * has fewer than K players ahead anywhere, so also fewer than K ahead in their own shard.
 */
public final class TopMerge {
    private TopMerge() {}

    private record Cursor(Standing head, Iterator<Standing> rest) implements Comparable<Cursor> {
        public int compareTo(Cursor o) { return head.compareTo(o.head); }
    }

    public static List<Standing> merge(List<List<Standing>> shards, int limit) {
        PriorityQueue<Cursor> heads = new PriorityQueue<>();
        for (List<Standing> shard : shards) advance(heads, shard.iterator());
        List<Standing> out = new ArrayList<>();
        while (out.size() < limit && !heads.isEmpty()) {
            Cursor best = heads.poll();
            out.add(best.head());
            advance(heads, best.rest());
        }
        return out;
    }

    private static void advance(PriorityQueue<Cursor> heads, Iterator<Standing> it) {
        if (it.hasNext()) heads.add(new Cursor(it.next(), it));
    }
}
