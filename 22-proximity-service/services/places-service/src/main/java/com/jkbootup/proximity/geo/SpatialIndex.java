package com.jkbootup.proximity.geo;

import java.util.List;

/** The contract that the scan, the geohash index, the quadtree and the cell index all keep, and that one set of tests checks for all four. */
public interface SpatialIndex {
    String name();

    /** Adds a point, or moves it when the id is known. */
    void put(Point p);

    /** @return whether the id was present */
    boolean remove(long id);

    /** The stored point, or null. */
    Point get(long id);

    int size();

    Answer within(Query q);

    /** The {@code q.limit()} nearest points no further than {@code q.radius()}. */
    Answer nearest(Query q);

    /** The cells that {@link #within} would open: for drawing, not for searching. Each is a closed ring of corners. */
    List<List<LatLng>> cells(Query q);
}
