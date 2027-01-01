package com.jkbootup.maps.core.route;

/**
 * What a search found and what it cost to find.
 *
 * @param millis  travel time, or -1 when there is no way
 * @param edges   the edges of the path in driving order
 * @param settled how many junctions the search looked at: the measure of work that does not depend on the computer
 * @param touched those junctions, when a trace was asked for; otherwise empty
 */
public record SearchResult(int millis, int[] edges, int settled, int[] touched) {
    static final int[] NONE = {};
    static SearchResult unreachable(int settled, int[] touched) { return new SearchResult(-1, NONE, settled, touched); }
    public boolean found() { return millis >= 0; }
}
