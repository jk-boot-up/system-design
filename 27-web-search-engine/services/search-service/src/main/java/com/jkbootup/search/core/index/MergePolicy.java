package com.jkbootup.search.core.index;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Decides which segments to join. Segments are put into tiers by size, each tier {@code factor} times larger than the one before. As soon as a tier holds
 * {@code factor} segments, they are joined into one of the next tier. A page is therefore written about log(pages / flush size) times in its life, and a
 * search visits at most {@code factor - 1} segments per tier.
 */
public final class MergePolicy {
    private final int factor, floor;
    private final double deadShare;

    public MergePolicy(int factor, int floorPages, double deadShare) { this.factor = factor; this.floor = floorPages; this.deadShare = deadShare; }

    public static MergePolicy standard() { return new MergePolicy(6, 200, 0.25); }

    int tier(int livePages) {
        int t = 0;
        for (long limit = floor; livePages > limit; limit *= factor) t++;
        return t;
    }

    /** Segments to join now, or an empty list. */
    public List<Snapshot.Part> pick(List<Snapshot.Part> parts) {
        List<Snapshot.Part> small = new ArrayList<>(parts);
        small.sort(Comparator.comparingInt(Snapshot.Part::livePages));
        for (int i = 0; i < small.size(); ) {
            int tier = tier(small.get(i).livePages()), end = i;
            while (end < small.size() && tier(small.get(end).livePages()) == tier) end++;
            if (end - i >= factor) return List.copyOf(small.subList(i, end));
            i = end;
        }
        // One segment with many deleted pages is rewritten alone: dead pages cost time in every search and distort the word counts.
        for (Snapshot.Part p : parts) if (p.segment().pageCount() >= 100 && p.deadCount() > deadShare * p.segment().pageCount()) return List.of(p);
        return List.of();
    }
}
