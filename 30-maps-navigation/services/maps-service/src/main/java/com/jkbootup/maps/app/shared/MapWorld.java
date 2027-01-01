package com.jkbootup.maps.app.shared;

import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.match.SegmentGrid;
import com.jkbootup.maps.core.route.CustomizableHierarchy;

/** Everything that depends only on the map: made once at start, then read by all threads. */
public record MapWorld(City city, CustomizableHierarchy hierarchy, SegmentGrid grid) {
    public RoadGraph graph() { return city.graph(); }
    public byte[] regions() { return hierarchy.dissection.region; }
    public int regionOf(int edge) { return regions()[graph().from[edge]]; }
}
