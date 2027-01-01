package com.jkbootup.maps.core.match;

import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.route.IntList;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * Finds the roads near a point: the map is covered with squares of 120 m, and each square lists the roads that pass through it. City streets
 * are spread evenly enough that a plain grid beats a tree: a lookup reads the point's square and its neighbours, with no levels to walk down.
 */
public final class SegmentGrid {
    private static final double CELL = 120;

    /** A place on a road. */
    public record Spot(int edge, double metresAlong, double distance) {}

    private final RoadGraph g;
    private final double minX, minY;
    private final int columns, rows;
    private final int[] head, edges;

    public SegmentGrid(RoadGraph g) {
        this.g = g;
        double x0 = Double.MAX_VALUE, y0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, y1 = -Double.MAX_VALUE;
        for (int v = 0; v < g.nodes; v++) {
            x0 = Math.min(x0, g.x[v]); x1 = Math.max(x1, g.x[v]);
            y0 = Math.min(y0, g.y[v]); y1 = Math.max(y1, g.y[v]);
        }
        minX = x0; minY = y0;
        columns = (int) ((x1 - x0) / CELL) + 1;
        rows = (int) ((y1 - y0) / CELL) + 1;
        IntList cellOf = new IntList(g.edges * 2), edgeOf = new IntList(g.edges * 2);
        for (int e = 0; e < g.edges; e++) {
            int a = g.from[e], b = g.to[e];
            int c0 = column(Math.min(g.x[a], g.x[b])), c1 = column(Math.max(g.x[a], g.x[b])), r0 = row(Math.min(g.y[a], g.y[b])), r1 = row(Math.max(g.y[a], g.y[b]));
            for (int r = r0; r <= r1; r++) for (int c = c0; c <= c1; c++) { cellOf.add(r * columns + c); edgeOf.add(e); }
        }
        head = new int[columns * rows + 1];
        edges = new int[cellOf.size()];
        for (int i = 0; i < cellOf.size(); i++) head[cellOf.get(i) + 1]++;
        for (int c = 0; c < columns * rows; c++) head[c + 1] += head[c];
        int[] next = head.clone();
        for (int i = 0; i < cellOf.size(); i++) edges[next[cellOf.get(i)]++] = edgeOf.get(i);
    }

    private int column(double x) { return (int) Math.max(0, Math.min(columns - 1, (x - minX) / CELL)); }
    private int row(double y) { return (int) Math.max(0, Math.min(rows - 1, (y - minY) / CELL)); }

    /** All roads within the radius, nearest first; both directions of a street are two roads. */
    public List<Spot> near(double x, double y, double radius, int limit) { return near(x, y, radius, limit, e -> true); }

    private List<Spot> near(double x, double y, double radius, int limit, IntPredicate usable) {
        List<Spot> found = new ArrayList<>();
        java.util.BitSet seen = new java.util.BitSet();
        for (int r = row(y - radius); r <= row(y + radius); r++)
            for (int c = column(x - radius); c <= column(x + radius); c++)
                for (int k = head[r * columns + c]; k < head[r * columns + c + 1]; k++) {
                    int e = edges[k];
                    if (seen.get(e)) continue;
                    seen.set(e);
                    if (!usable.test(e)) continue;
                    Spot s = project(e, x, y);
                    if (s.distance <= radius) found.add(s);
                }
        found.sort(Comparator.comparingDouble(Spot::distance).thenComparingInt(Spot::edge));
        return found.size() <= limit ? found : new ArrayList<>(found.subList(0, limit));
    }

    /** The nearest road, looking further and further; null when nothing lies within the limit. */
    public Spot nearest(double x, double y, double limit) { return nearest(x, y, limit, e -> true); }

    /** @param usable leaves roads out, such as closed ones: a trip that starts on a closed bridge starts at the next open road */
    public Spot nearest(double x, double y, double limit, IntPredicate usable) {
        for (double r = 60; ; r = Math.min(limit, r * 2.5)) {
            List<Spot> s = near(x, y, r, 1, usable);
            if (!s.isEmpty()) return s.getFirst();
            if (r >= limit) return null;
        }
    }

    public Spot project(int e, double x, double y) {
        double ax = g.x[g.from[e]], ay = g.y[g.from[e]], dx = g.x[g.to[e]] - ax, dy = g.y[g.to[e]] - ay;
        double t = Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / Math.max(1e-9, dx * dx + dy * dy)));
        return new Spot(e, t * g.metres[e], Math.hypot(x - ax - t * dx, y - ay - t * dy));
    }
}
