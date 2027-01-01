package com.jkbootup.maps.core.route;

import com.jkbootup.maps.core.city.RoadGraph;

import java.util.Arrays;

/**
 * Orders the junctions by looking only at the map, never at the weights. Find a small set of junctions whose removal cuts the city in two (the
 * separator), give them the highest ranks, and do the same in each half. A river city gives itself away: the first separators are its bridges
 * and a few avenues.
 *
 * The same cuts give the regions by which traffic data is partitioned: after {@link #REGION_LEVELS} cuts there are eight of them.
 */
public final class NestedDissection {
    public static final int REGION_LEVELS = 3, REGIONS = 1 << REGION_LEVELS;
    private static final double[] SPLITS = {0.38, 0.44, 0.5, 0.56, 0.62};
    private static final double[][] DIRECTIONS = {{1, 0}, {0, 1}, {0.7071, 0.7071}, {0.7071, -0.7071}};

    private final RoadGraph g;
    /** order[r] is the junction of rank r. */
    public final int[] order;
    public final byte[] region;
    /** How many junctions the very first cut needed. */
    public int topSeparator;
    private final int[] side;
    private int stamp;
    private int next;

    private NestedDissection(RoadGraph g) {
        this.g = g;
        this.order = new int[g.nodes];
        this.region = new byte[g.nodes];
        this.side = new int[g.nodes];
        this.next = g.nodes;
        int[] all = new int[g.nodes];
        Arrays.setAll(all, i -> i);
        dissect(all, 0, 0);
    }

    public static NestedDissection of(RoadGraph g) { return new NestedDissection(g); }

    private void dissect(int[] set, int depth, int code) {
        if (depth == REGION_LEVELS) for (int v : set) region[v] = (byte) code;
        if (set.length <= 3) {
            if (depth < REGION_LEVELS) for (int v : set) region[v] = (byte) (code << (REGION_LEVELS - depth));
            for (int v : set) order[--next] = v;
            return;
        }
        int[] best = null, bestSorted = null;
        int bestSplit = 0;
        double bestScore = Double.MAX_VALUE;
        for (double[] dir : DIRECTIONS) {
            int[] sorted = sortAlong(set, dir);
            for (double share : SPLITS) {
                int split = Math.max(1, Math.min(set.length - 1, (int) (set.length * share)));
                int[] sep = separator(sorted, split);
                // A lopsided cut must be clearly smaller to be worth it: a deep tree makes every later query longer.
                double balance = Math.min(split, set.length - split) / (double) set.length, score = (sep.length + 0.5) / Math.pow(balance, 0.6);
                if (score < bestScore) { bestScore = score; best = sep; bestSorted = sorted; bestSplit = split; }
            }
        }
        if (depth == 0) topSeparator = best.length;
        for (int v : best) {
            order[--next] = v;
            if (depth < REGION_LEVELS) region[v] = (byte) (code << (REGION_LEVELS - depth));
        }
        int gone = ++stamp;
        for (int v : best) side[v] = gone;
        // Both halves are copied before going deeper, because deeper cuts reuse the stamps.
        int[] left = without(bestSorted, 0, bestSplit, gone), right = without(bestSorted, bestSplit, bestSorted.length, gone);
        dissect(left, depth + 1, code << 1);
        dissect(right, depth + 1, code << 1 | 1);
    }

    private int[] without(int[] a, int from, int to, int gone) {
        int[] r = new int[to - from];
        int n = 0;
        for (int i = from; i < to; i++) if (side[a[i]] != gone) r[n++] = a[i];
        return Arrays.copyOf(r, n);
    }

    private int[] sortAlong(int[] set, double[] dir) {
        long[] keys = new long[set.length];
        for (int i = 0; i < set.length; i++) {
            long k = Math.round((g.x[set[i]] * dir[0] + g.y[set[i]] * dir[1]) * 16) + (1L << 30);
            keys[i] = k << 32 | set[i];
        }
        Arrays.sort(keys);
        int[] r = new int[set.length];
        for (int i = 0; i < r.length; i++) r[i] = (int) keys[i];
        return r;
    }

    /** The smaller of the two shores of the cut: every road between the halves has an end in it. */
    private int[] separator(int[] sorted, int split) {
        int a = ++stamp, b = ++stamp;
        for (int i = 0; i < sorted.length; i++) side[sorted[i]] = i < split ? a : b;
        int[] shoreA = shore(sorted, 0, split, b), shoreB = shore(sorted, split, sorted.length, a);
        return shoreA.length <= shoreB.length ? shoreA : shoreB;
    }

    private int[] shore(int[] sorted, int from, int to, int other) {
        IntList l = new IntList();
        for (int i = from; i < to; i++) if (touches(sorted[i], other)) l.add(sorted[i]);
        return l.toArray();
    }

    private boolean touches(int v, int other) {
        for (int e = g.head[v]; e < g.head[v + 1]; e++) if (side[g.to[e]] == other) return true;
        for (int k = g.inHead[v]; k < g.inHead[v + 1]; k++) if (side[g.from[g.inEdge[k]]] == other) return true;
        return false;
    }
}
