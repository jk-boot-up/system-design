package com.jkbootup.proximity.friends.core;

/** The little geometry this service needs: a distance, and the snapping that hides an exact position. */
public final class Geo {
    static final double RADIUS_METRES = 6_371_008.7714;
    private static final double METRES_PER_DEGREE = Math.toRadians(1) * RADIUS_METRES;

    public record Spot(double lat, double lng) {
        public Spot {
            if (!(lat >= -90 && lat <= 90)) throw new IllegalArgumentException("latitude must be between -90 and 90");
            if (!(lng >= -180 && lng <= 180)) throw new IllegalArgumentException("longitude must be between -180 and 180");
        }
    }

    private Geo() {}

    public static double distance(Spot x, Spot y) {
        double p = Math.toRadians(x.lat()), q = Math.toRadians(y.lat());
        double a = Math.sin((q - p) / 2), b = Math.sin(Math.toRadians(y.lng() - x.lng()) / 2);
        return 2 * RADIUS_METRES * Math.asin(Math.min(1, Math.sqrt(a * a + Math.cos(p) * Math.cos(q) * b * b)));
    }

    /**
     * The centre of the grid cell that holds the position. Every position in a cell gives the same answer, so asking a thousand times tells no
     * more than asking once. Random noise would be worse: the average of many noisy positions is the true one.
     *
     * <p>The number of columns shrinks towards the poles, so that a cell is about as wide as it is high everywhere.
     */
    public static Spot snap(Spot s, double cellMetres) {
        long rows = Math.max(1, Math.round(180 * METRES_PER_DEGREE / cellMetres));
        double height = 180.0 / rows;
        double lat = -90 + (Math.min(rows - 1, Math.floor((s.lat() + 90) / height)) + 0.5) * height;
        long columns = Math.max(1, Math.round(360 * METRES_PER_DEGREE * Math.cos(Math.toRadians(lat)) / cellMetres));
        double width = 360.0 / columns;
        double lng = -180 + (Math.min(columns - 1, Math.floor((s.lng() + 180) / width)) + 0.5) * width;
        return new Spot(lat, lng);
    }
}
