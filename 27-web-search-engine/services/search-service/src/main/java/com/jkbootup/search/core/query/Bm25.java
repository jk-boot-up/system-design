package com.jkbootup.search.core.query;

/**
 * How well a word describes a page. Three ideas in one formula: a rare word says more than a common one; the tenth occurrence adds much less than the
 * second; and a word in a short page counts more than the same word in a long one.
 *
 * <pre>
 *   idf   = ln(1 + (N - df + 0.5) / (df + 0.5))
 *   score = idf · tf / (tf + k1 · (1 - b + b · length / average length))
 * </pre>
 *
 * The fraction stays below 1, so a word can never add more than its idf, however often a spammer repeats it.
 */
public final class Bm25 {
    public static final double K1 = 1.2, B = 0.75;

    private final double averageLength;

    public Bm25(double averageLength) { this.averageLength = Math.max(1, averageLength); }

    public static double idf(long pages, long df) { return Math.log(1 + (pages - df + 0.5) / (df + 0.5)); }

    public double score(double idf, int tf, int length) {
        return idf * tf / (tf + K1 * (1 - B + B * length / averageLength));
    }
}
