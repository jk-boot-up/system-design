package com.jkbootup.ride.geo;

public final class GeoMath {
    public static final double EARTH_RADIUS_M = 6_371_008.8;

    private GeoMath() {}

    /** Great-circle distance in metres (haversine). */
    public static double distanceM(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** The smaller side of a cell, in metres, at the cell's latitude: the distance one ring of neighbours is guaranteed to cover. */
    public static double minCellSideM(Geohash.Bounds b) {
        double height = distanceM(b.latMin(), b.centerLon(), b.latMax(), b.centerLon());
        double lat = Math.abs(b.centerLat()) > 89.9 ? b.latMin() * Math.signum(b.centerLat()) : b.centerLat();
        double width = distanceM(lat, b.lonMin(), lat, b.lonMax());
        return Math.max(1, Math.min(height, width));
    }
}
