package com.jkbootup.maps.core.route;

/** One way to find the fastest path between two junctions. Every implementation must return the same travel time. */
public interface Router {
    String name();

    /** @param trace also report which junctions were looked at, for drawing the search */
    SearchResult route(int source, int target, boolean trace);
}
