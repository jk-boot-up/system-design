package com.jkbootup.search.core.rank;

import java.util.Arrays;

/** Collects links between page ids and turns them into the two arrays that {@link PageRank} walks. */
public final class LinkGraph {
    private final long[] ids;
    private final int[] offsets, targets;

    private LinkGraph(long[] ids, int[] offsets, int[] targets) { this.ids = ids; this.offsets = offsets; this.targets = targets; }

    /**
     * {@code links[i]} are the ids that page {@code ids[i]} links to. Links to unknown pages, to the page itself, and repeated links are left out: a page
     * must not raise itself, nor vote twice.
     */
    public static LinkGraph of(long[] ids, long[][] links) {
        Integer[] order = new Integer[ids.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Long.compare(ids[a], ids[b]));
        long[] sorted = new long[ids.length];
        for (int i = 0; i < sorted.length; i++) sorted[i] = ids[order[i]];
        int[] offsets = new int[ids.length + 1], targets = new int[Arrays.stream(links).mapToInt(l -> l.length).sum()];
        int n = 0;
        for (int i = 0; i < sorted.length; i++) {
            offsets[i] = n;
            for (long to : Arrays.stream(links[order[i]]).distinct().sorted().toArray()) {
                int t = Arrays.binarySearch(sorted, to);
                if (t >= 0 && t != i) targets[n++] = t;
            }
        }
        offsets[ids.length] = n;
        return new LinkGraph(sorted, offsets, Arrays.copyOf(targets, n));
    }

    public long[] ids() { return ids; }
    public int links() { return targets.length; }
    public PageRank.Result rank(double tolerance, int maxRounds) { return PageRank.compute(offsets, targets, tolerance, maxRounds); }
}
