package com.jkbootup.maps.core.city;

/** The kinds of road. The order matters: a lower ordinal is a more important road, which is drawn at lower zoom levels. */
public enum RoadClass {
    MOTORWAY(90, 9), ARTERIAL(60, 11), COLLECTOR(50, 13), LOCAL(30, 14);

    public static final int MAX_KMH = 90;
    private static final RoadClass[] ALL = values();

    public final int freeKmh;
    /** The lowest zoom level at which this class is part of a tile. */
    public final int minZoom;

    RoadClass(int freeKmh, int minZoom) {
        this.freeKmh = freeKmh;
        this.minZoom = minZoom;
    }

    public static RoadClass of(int ordinal) {
        return ALL[ordinal];
    }
}
