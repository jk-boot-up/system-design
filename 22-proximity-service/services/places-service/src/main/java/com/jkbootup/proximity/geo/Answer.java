package com.jkbootup.proximity.geo;

import java.util.List;

/**
 * @param hits       nearest first; equal distances in order of id, so that every index gives the same list
 * @param matched    how many points matched before the limit was applied
 * @param cells      cells, tree nodes or ranges the index opened
 * @param candidates points whose distance was computed: the work an index is there to avoid
 */
public record Answer(List<Hit> hits, int matched, int cells, int candidates) {
    public record Hit(Point point, double distance) {}
}
