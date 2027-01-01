package com.jkbootup.search.core.index;

import java.util.Arrays;

/**
 * The query-independent part of the score for each page, made from its PageRank. Kept outside the segments: ranks are computed again for all pages
 * at once, and that must not force a single page to be indexed again.
 */
public final class PriorTable {
    /** The most that a famous page gains. About as much as one fairly rare word, so fame can order good answers but not replace them. */
    public static final double WEIGHT = 1.5;
    public static final PriorTable EMPTY = new PriorTable(new long[0], new float[0], 0);

    private final long[] ids;
    private final float[] priors;
    private final long version;

    private PriorTable(long[] ids, float[] priors, long version) { this.ids = ids; this.priors = priors; this.version = version; }

    /** {@code ids} must be sorted. {@code relativeRanks} are PageRank times the number of pages, so the average page has 1. */
    public static PriorTable of(long[] ids, double[] relativeRanks, long version) {
        float[] p = new float[ids.length];
        for (int i = 0; i < p.length; i++) p[i] = prior(relativeRanks[i]);
        return new PriorTable(ids, p, version);
    }

    /** Rises quickly at first, then flattens. The upper limit is what lets a search skip pages safely. */
    public static float prior(double relativeRank) { return (float) (WEIGHT * relativeRank / (relativeRank + 3)); }

    public long version() { return version; }
    public int size() { return ids.length; }

    /** A page nobody has ranked yet gets nothing: new pages must first be found by their words. */
    public float get(long pageId) {
        int i = Arrays.binarySearch(ids, pageId);
        return i < 0 ? 0 : priors[i];
    }
}
