package com.jkbootup.proximity.geo;

import java.util.ArrayList;
import java.util.List;

/**
 * Points sorted by their 60-bit geohash. A search picks the longest prefix whose cells are at least one radius wide and high. The circle then
 * cannot reach past the direct neighbours, so at most 9 prefix ranges hold every answer.
 */
public final class GeohashIndex extends LockedIndex {
    private final SortedPoints points = new SortedPoints();

    @Override public String name() { return "geohash"; }

    @Override void insert(Point p) { points.add(Geohash.bits(p.lat(), p.lng()), p); }

    @Override void delete(Point p) { points.remove(Geohash.bits(p.lat(), p.lng()), p.id()); }

    /**
     * One letter more makes a cell 8 times narrower and 4 times lower, or the other way round, so the fit is coarse. A cell also gets narrower
     * towards the poles: the width is measured at the circle's edge nearest to a pole. 0 means that no prefix is safe.
     */
    static int prefixLength(Query q) {
        double lat = Math.abs(q.centre().lat()) + Math.toDegrees(q.radius() / Sphere.RADIUS_METRES);
        if (lat >= 90) return 0;
        double degree = Math.toRadians(1) * Sphere.RADIUS_METRES, narrow = Math.cos(Math.toRadians(lat));
        for (int n = Geohash.MAX_LENGTH; n > 0; n--)
            if (Geohash.heightDegrees(n) * degree >= q.radius() && Geohash.widthDegrees(n) * degree * narrow >= q.radius()) return n;
        return 0;
    }

    private static List<Long> prefixes(Query q, int n) {
        List<Long> out = new ArrayList<>(9);
        for (long prefix : Geohash.withNeighbours(q.centre().lat(), q.centre().lng(), n))
            if (Geohash.box(prefix, n).distanceTo(q.centre().lat(), q.centre().lng()) <= q.radius()) out.add(prefix);      // a corner the circle misses
        return out;
    }

    @Override
    void collect(Query q, Collector to) {
        int n = prefixLength(q);
        if (n == 0) {                                                     // at a pole every geohash cell is a thin slice: look at everything
            to.openedCell();
            points.range(Long.MIN_VALUE, Long.MAX_VALUE, to::offer);
            return;
        }
        int free = 60 - 5 * n;
        for (long prefix : prefixes(q, n)) {
            to.openedCell();
            points.range(prefix << free, (prefix + 1 << free) - 1, to::offer);
        }
    }

    @Override
    public List<List<LatLng>> cells(Query q) {
        int n = prefixLength(q);
        if (n == 0) return List.of(Rings.of(GeoBox.WORLD));
        return prefixes(q, n).stream().map(p -> Rings.of(Geohash.box(p, n))).toList();
    }
}
