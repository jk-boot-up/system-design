package com.jkbootup.search.core.rank;

import java.util.Arrays;

/**
 * Fame by links. Picture a reader who follows a random link on each page and, now and then, jumps to a random page. The share of time spent on a page is
 * its rank: a link from a page that is itself visited often is worth more than a hundred links from pages nobody visits.
 *
 * <p>The graph is stored as two int arrays instead of objects: {@code targets[offsets[p] … offsets[p + 1]]} are the pages that p links to.
 */
public final class PageRank {
    public static final double FOLLOW = 0.85;

    public record Result(double[] rank, int rounds, double lastChange) { }

    private PageRank() { }

    public static Result compute(int[] offsets, int[] targets, double tolerance, int maxRounds) {
        int n = offsets.length - 1;
        if (n == 0) return new Result(new double[0], 0, 0);
        double[] rank = new double[n], next = new double[n];
        Arrays.fill(rank, 1.0 / n);
        double change = Double.MAX_VALUE;
        int round = 0;
        while (round < maxRounds && change > tolerance) {
            double stuck = 0;                                     // pages without links: the reader jumps from there to anywhere
            Arrays.fill(next, 0);
            for (int p = 0; p < n; p++) {
                int links = offsets[p + 1] - offsets[p];
                if (links == 0) { stuck += rank[p]; continue; }
                double share = rank[p] / links;
                for (int i = offsets[p]; i < offsets[p + 1]; i++) next[targets[i]] += share;
            }
            double base = (1 - FOLLOW) / n + FOLLOW * stuck / n;
            change = 0;
            for (int p = 0; p < n; p++) {
                next[p] = base + FOLLOW * next[p];
                change += Math.abs(next[p] - rank[p]);
            }
            double[] t = rank; rank = next; next = t;
            round++;
        }
        return new Result(rank, round, change);
    }
}
