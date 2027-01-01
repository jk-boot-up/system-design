package com.jkbootup.proximity.geo;

/** A rectangle in latitude and longitude that does not cross the 180th meridian. Geohash cells and quadtree nodes are such rectangles. */
public record GeoBox(double south, double west, double north, double east) {
    public static final GeoBox WORLD = new GeoBox(-90, -180, 90, 180);

    public boolean contains(double lat, double lng) { return lat >= south && lat <= north && lng >= west && lng <= east; }

    /**
     * The exact shortest distance from a point to this rectangle, 0 inside. Because this is a distance on the sphere and not a comparison of
     * degrees, an index that keeps only the boxes with {@code distanceTo(centre) <= radius} is right at the poles and across the
     * 180th meridian without a special case for either.
     */
    public double distanceTo(double lat, double lng) {
        if (lng >= west && lng <= east) {
            if (lat < south) return Math.toRadians(south - lat) * Sphere.RADIUS_METRES;
            if (lat > north) return Math.toRadians(lat - north) * Sphere.RADIUS_METRES;
            return 0;
        }
        // Outside the longitude span, moving along a parallel towards the nearer side only brings us closer: the nearest point is on a side.
        return Math.min(toMeridian(lat, lng, west), toMeridian(lat, lng, east));
    }

    /**
     * The cosine of the distance to a point at latitude p on a meridian is A·sin(p) + B·cos(p), whose maximum is at atan2(A, B). When that lies
     * outside the side, the maximum is at one of its ends.
     */
    private double toMeridian(double lat, double lng, double meridian) {
        double p = Math.toRadians(lat);
        double best = Math.toDegrees(Math.atan2(Math.sin(p), Math.cos(p) * Math.cos(Math.toRadians(lng - meridian))));
        if (best >= south && best <= north) return Sphere.distance(lat, lng, best, meridian);
        return Math.min(Sphere.distance(lat, lng, south, meridian), Sphere.distance(lat, lng, north, meridian));
    }
}
