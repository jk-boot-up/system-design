package com.jkbootup.maps.core.city;

/**
 * Metres around the city's centre to latitude and longitude, and back. Over 20 km a flat earth is off by less than one part in 100 000,
 * and a plane makes every distance a hypot instead of four trigonometric calls.
 */
public record Projection(double lat0, double lon0) {
    private static final double METRES_PER_DEGREE = 111_320;

    public double lat(double y) { return lat0 + y / METRES_PER_DEGREE; }
    public double lon(double x) { return lon0 + x / (METRES_PER_DEGREE * Math.cos(Math.toRadians(lat0))); }
    public double y(double lat) { return (lat - lat0) * METRES_PER_DEGREE; }
    public double x(double lon) { return (lon - lon0) * METRES_PER_DEGREE * Math.cos(Math.toRadians(lat0)); }
}
