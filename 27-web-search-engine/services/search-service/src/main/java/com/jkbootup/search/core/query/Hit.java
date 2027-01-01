package com.jkbootup.search.core.query;

import java.util.Comparator;

/** One page found. {@code score = text + prior}. */
public record Hit(long pageId, double score, double text, double prior, long fingerprint) {
    /** Best first. Equal scores are ordered by page id, so that the same query gives the same order on every machine. */
    public static final Comparator<Hit> BEST_FIRST = Comparator.comparingDouble(Hit::score).reversed().thenComparingLong(Hit::pageId);
}
