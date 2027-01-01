package com.jkbootup.proximity.geo;

/**
 * Distances on a sphere. The real Earth is flattened, so a sphere is wrong by up to about 0.5 %: 25 m in 5 km, less than the error of a phone
 * indoors. PostGIS uses the same mean radius when it is told not to use the spheroid, which lets the tests compare results exactly.
 */
public final class Sphere {
    public static final double RADIUS_METRES = 6_371_008.7714;
    /** Half the way round the Earth: no two points are further apart. */
    public static final double MAX_DISTANCE = Math.PI * RADIUS_METRES;

    private Sphere() {}

    /** Haversine formula: unlike the law of cosines it keeps its precision for points a few metres apart, which is the normal case here. */
    public static double distance(double lat1, double lng1, double lat2, double lng2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double a = Math.sin((p2 - p1) / 2), b = Math.sin(Math.toRadians(lng2 - lng1) / 2);
        double h = a * a + Math.cos(p1) * Math.cos(p2) * b * b;
        return 2 * RADIUS_METRES * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    public static double distance(LatLng a, LatLng b) { return distance(a.lat(), a.lng(), b.lat(), b.lng()); }

    /** The point reached by walking {@code metres} from {@code from} in the direction {@code bearing} (degrees clockwise from north). */
    public static LatLng walk(LatLng from, double metres, double bearing) {
        double d = metres / RADIUS_METRES, b = Math.toRadians(bearing), p = Math.toRadians(from.lat());
        double sin = Math.sin(p) * Math.cos(d) + Math.cos(p) * Math.sin(d) * Math.cos(b);
        double lat = Math.asin(Math.clamp(sin, -1.0, 1.0));
        double lng = Math.toRadians(from.lng()) + Math.atan2(Math.sin(b) * Math.sin(d) * Math.cos(p), Math.cos(d) - Math.sin(p) * Math.sin(lat));
        return new LatLng(Math.toDegrees(lat), wrap(Math.toDegrees(lng)));
    }

    /** Brings a longitude back into -180..180. */
    public static double wrap(double lng) {
        double x = (lng + 180) % 360;
        return (x < 0 ? x + 360 : x) - 180;
    }
}
