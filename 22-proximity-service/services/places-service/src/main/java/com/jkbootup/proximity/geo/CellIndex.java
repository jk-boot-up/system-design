package com.jkbootup.proximity.geo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Points sorted by their {@link Cell} number. A search covers the circle with a few cells of mixed sizes, joins cells that follow each other on
 * the curve, and scans one range for each. {@code maxCells} is the dial: more cells follow the circle more closely (fewer points to check) but
 * mean more ranges to look up.
 */
public final class CellIndex extends LockedIndex {
    record Range(long from, long to) {}

    /** Splitting stops at about 1/64 of the area of the circle's square: smaller cells cost more lookups than the points they save. */
    private static final double SMALLEST_PART = 0.125;
    /** Slack for rounding, in radians: 6 mm on the ground. A cell too many is harmless, a cell too few loses an answer. */
    private static final double SLACK = 1e-9;

    private final SortedPoints points = new SortedPoints();
    private final int maxCells;

    public CellIndex() { this(16); }

    public CellIndex(int maxCells) {
        if (maxCells < 6) throw new IllegalArgumentException("a circle can touch all 6 faces of the cube, so at least 6 cells are needed");
        this.maxCells = maxCells;
    }

    @Override public String name() { return "cells"; }

    @Override void insert(Point p) { points.add(Cell.of(p.lat(), p.lng()), p); }

    @Override void delete(Point p) { points.remove(Cell.of(p.lat(), p.lng()), p.id()); }

    /** Cells that together contain the whole circle. */
    static List<Long> cover(LatLng centre, double radius, int maxCells) {
        double[] c = Cell.vector(centre.lat(), centre.lng());
        double angle = radius / Sphere.RADIUS_METRES + SLACK;
        // The side of a cell is about a quarter of the way round the Earth, divided by 2 for each level.
        int smallest = Math.clamp((int) Math.ceil(Math.log(Math.PI / 2 / (SMALLEST_PART * 2 * angle)) / Math.log(2)), 0, Cell.MAX_LEVEL);
        List<Long> done = new ArrayList<>();
        PriorityQueue<Long> open = new PriorityQueue<>(Comparator.comparingInt(Cell::level));      // always refine the largest
        for (long cell : start(centre, c, angle, smallest)) open.add(cell);
        while (!open.isEmpty()) {
            long cell = open.poll();
            if (Cell.level(cell) >= smallest) { done.add(cell); continue; }
            long[] parts = new long[4];
            int n = 0, whole = 0;
            for (int k = 0; k < 4; k++) {
                long part = Cell.child(cell, k);
                Cell.Relation r = Cell.relation(part, c, angle);
                if (r == Cell.Relation.OUTSIDE) continue;
                if (r == Cell.Relation.INSIDE) whole++;
                parts[n++] = part;
            }
            // All four parts inside: dividing would only mean more ranges for the same places.
            if (whole == 4 || done.size() + open.size() + n > maxCells) { done.add(cell); continue; }
            for (int k = 0; k < n; k++) open.add(parts[k]);
        }
        return done;
    }

    /**
     * Where to begin. From the six faces it is 17 levels down to the cells of a 100 m circle, with four cells to look at on each. Most of that is
     * saved by climbing up from the centre until one cell holds the whole circle. At a corner of the cube none does; then we begin at the faces.
     */
    private static List<Long> start(LatLng centre, double[] c, double angle, int smallest) {
        long leaf = Cell.of(centre.lat(), centre.lng());
        for (int level = Math.max(0, smallest - 4); level >= 0; level--) {
            long cell = Cell.parent(leaf, level);
            if (Cell.holdsCircle(cell, c, angle)) return List.of(cell);
        }
        List<Long> faces = new ArrayList<>();
        for (int f = 0; f < 6; f++) if (Cell.relation(Cell.face(f), c, angle) != Cell.Relation.OUTSIDE) faces.add(Cell.face(f));
        return faces;
    }

    static List<Range> ranges(List<Long> cells) {
        List<Range> out = new ArrayList<>();
        for (long cell : cells.stream().sorted().toList()) {
            Range last = out.isEmpty() ? null : out.getLast();
            // Range ends are odd numbers, so the next cell on the curve starts 2 later.
            if (last != null && last.to() + 2 == Cell.rangeMin(cell)) out.set(out.size() - 1, new Range(last.from(), Cell.rangeMax(cell)));
            else out.add(new Range(Cell.rangeMin(cell), Cell.rangeMax(cell)));
        }
        return out;
    }

    @Override
    void collect(Query q, Collector to) {
        for (Range r : ranges(cover(q.centre(), q.radius(), maxCells))) {
            to.openedCell();
            points.range(r.from(), r.to(), to::offer);
        }
    }

    @Override
    public List<List<LatLng>> cells(Query q) { return cover(q.centre(), q.radius(), maxCells).stream().map(Cell::corners).toList(); }
}
