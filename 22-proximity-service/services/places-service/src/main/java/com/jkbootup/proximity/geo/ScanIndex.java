package com.jkbootup.proximity.geo;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** No index at all: every search looks at every point. Too slow to serve, too simple to be wrong: the tests measure the others against it. */
public final class ScanIndex extends LockedIndex {
    private final Set<Point> all = new HashSet<>();

    @Override public String name() { return "scan"; }

    @Override void insert(Point p) { all.add(p); }

    @Override void delete(Point p) { all.remove(p); }

    @Override
    void collect(Query q, Collector to) {
        to.openedCell();
        all.forEach(to::offer);
    }

    @Override public List<List<LatLng>> cells(Query q) { return List.of(Rings.of(GeoBox.WORLD)); }
}
