package com.jkbootup.maps.core.match;

import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.route.LocalSearch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Finds the roads that a noisy series of positions was driven on. Taking the nearest road for every position jumps to side streets and to
 * the wrong direction; here a whole series is judged at once. It is a hidden Markov model: the road is the hidden state, a position far from a
 * road is unlikely, and a step whose way along the roads is much longer than the straight line is unlikely too. Viterbi's algorithm keeps, for each
 * candidate road, only the best history that ends there.
 *
 * Not safe for several threads.
 */
public final class HmmMatcher {
    /** Typical error of a phone's position in metres. */
    static final double SIGMA = 10;
    /** How fast the likelihood falls when driven and straight distance differ, in metres. */
    static final double BETA = 12;
    private static final double RADIUS = 45;
    private static final int CANDIDATES = 8;
    static final double FASTEST_METRES_PER_SECOND = 60;

    public record Point(double x, double y, long atMillis) {}

    /**
     * @param fromPrevious the roads between the previous point's road and this one, both excluded
     * @param starts       true when there is no believable way from the previous point: the series begins anew here
     */
    public record Matched(int edge, double metresAlong, int[] fromPrevious, boolean starts) {}

    private static final int[] EMPTY = {};

    private final RoadGraph g;
    private final SegmentGrid grid;
    private final LocalSearch local;

    public HmmMatcher(RoadGraph g, SegmentGrid grid) {
        this.g = g;
        this.grid = grid;
        this.local = new LocalSearch(g);
    }

    private static final class Layer {
        List<SegmentGrid.Spot> spots;
        double[] score;
        int[] previous;
        int[][] way;
        boolean starts;
    }

    /** One entry per point, null where no road is near. */
    public List<Matched> match(List<Point> points) {
        Layer[] layers = new Layer[points.size()];
        int before = -1;
        for (int i = 0; i < layers.length; i++) {
            Point p = points.get(i);
            List<SegmentGrid.Spot> spots = grid.near(p.x, p.y, RADIUS, CANDIDATES);
            if (spots.isEmpty()) continue;                         // a hole, such as a car park: bridge it
            Layer l = layers[i] = new Layer();
            l.spots = spots;
            l.score = new double[spots.size()];
            l.previous = new int[spots.size()];
            l.way = new int[spots.size()][];
            boolean joined = before >= 0 && step(layers[before], l, points.get(before), p);
            if (!joined) {
                l.starts = true;
                Arrays.fill(l.previous, -1);
                Arrays.fill(l.way, EMPTY);
                for (int k = 0; k < l.score.length; k++) l.score[k] = emission(spots.get(k));
            }
            before = i;
        }
        return readBack(layers, before);
    }

    private boolean step(Layer a, Layer b, Point pa, Point pb) {
        double straight = Math.hypot(pa.x - pb.x, pa.y - pb.y), seconds = (pb.atMillis - pa.atMillis) / 1000.0;
        // Longer than twice the straight line is a detour nobody drives; more than 60 metres a second is a drive nobody survives.
        double limit = Math.min(2 * straight, FASTEST_METRES_PER_SECOND * seconds) + 120;
        Arrays.fill(b.score, Double.NEGATIVE_INFINITY);
        boolean any = false;
        for (int i = 0; i < a.score.length; i++) {
            if (a.score[i] == Double.NEGATIVE_INFINITY) continue;
            SegmentGrid.Spot s = a.spots.get(i);
            double left = g.metres[s.edge()] - s.metresAlong();
            local.from(g.to[s.edge()], limit - left);
            for (int k = 0; k < b.score.length; k++) {
                SegmentGrid.Spot t = b.spots.get(k);
                // On the same road a small step backwards is noise of a standing car, not a trip round the block.
                boolean same = s.edge() == t.edge() && t.metresAlong() >= s.metresAlong() - 3 * SIGMA;
                double driven = same ? Math.abs(t.metresAlong() - s.metresAlong()) : left + local.metresTo(g.from[t.edge()]) + t.metresAlong();
                if (driven > limit) continue;
                double score = a.score[i] - Math.abs(driven - straight) / BETA + emission(t);
                if (score <= b.score[k]) continue;
                b.score[k] = score;
                b.previous[k] = i;
                b.way[k] = same ? EMPTY : local.pathTo(g.from[t.edge()]);
                any = true;
            }
        }
        return any;
    }

    private static double emission(SegmentGrid.Spot s) {
        double z = s.distance() / SIGMA;
        return -0.5 * z * z;
    }

    private static List<Matched> readBack(Layer[] layers, int last) {
        List<Matched> r = new ArrayList<>(Collections.nCopies(layers.length, null));
        int k = -1;
        for (int i = last; i >= 0; i--) {
            Layer l = layers[i];
            if (l == null) continue;
            if (k < 0) for (int c = 0; c < l.score.length; c++) if (k < 0 || l.score[c] > l.score[k]) k = c;
            SegmentGrid.Spot s = l.spots.get(k);
            r.set(i, new Matched(s.edge(), s.metresAlong(), l.way[k], l.starts));
            k = l.starts ? -1 : l.previous[k];
        }
        return r;
    }
}
