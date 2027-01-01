package com.jkbootup.maps.core.city;

import java.util.List;

/** The generated map: roads, and what is drawn under and over them. The edition names exactly this content. */
public record City(String name, String edition, RoadGraph graph, List<Area> areas, List<Place> places, List<Bridge> bridges) {

    /** A closed outline, x and y in turn, in metres. */
    public record Area(String kind, String name, float[] outline) {}

    public record Place(String name, String kind, int node) {}

    /** Both directions of a bridge: the edge to the east bank and the edge back. */
    public record Bridge(String name, int eastward, int westward) {}

    public Bridge bridge(String name) {
        return bridges.stream().filter(b -> b.name().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    public Place place(String kind) {
        return places.stream().filter(p -> p.kind().equals(kind)).findFirst().orElseThrow();
    }
}
