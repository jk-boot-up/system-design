package com.jkbootup.ride.geo;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Geohash: interleave the bits of a binary search on longitude and latitude and write them in base 32. Nearby points share a prefix, so a
 * cell is a string key; precision 6 is about 1.2 km x 0.6 km. Neighbours are found by encoding the points one cell-size away from the
 * centre, which avoids the lookup tables of the textbook algorithm and handles the date line (longitude wraps) and the poles (clamped).
 */
public final class Geohash {
    private static final String BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz";

    public record Bounds(double latMin, double latMax, double lonMin, double lonMax) {
        public double centerLat() { return (latMin + latMax) / 2; }

        public double centerLon() { return (lonMin + lonMax) / 2; }

        public double height() { return latMax - latMin; }

        public double width() { return lonMax - lonMin; }
    }

    private Geohash() {}

    public static String encode(double lat, double lon, int precision) {
        if (precision < 1 || precision > 12) throw new IllegalArgumentException("precision 1..12");
        if (lat < -90 || lat > 90 || lon < -180 || lon > 180 || Double.isNaN(lat) || Double.isNaN(lon)) throw new IllegalArgumentException("coordinates out of range");
        double latMin = -90, latMax = 90, lonMin = -180, lonMax = 180;
        StringBuilder sb = new StringBuilder(precision);
        boolean evenBit = true;                       // the first bit is longitude
        int bit = 0, ch = 0;
        while (sb.length() < precision) {
            if (evenBit) {
                double mid = (lonMin + lonMax) / 2;
                if (lon >= mid) { ch = (ch << 1) | 1; lonMin = mid; } else { ch <<= 1; lonMax = mid; }
            } else {
                double mid = (latMin + latMax) / 2;
                if (lat >= mid) { ch = (ch << 1) | 1; latMin = mid; } else { ch <<= 1; latMax = mid; }
            }
            evenBit = !evenBit;
            if (++bit == 5) { sb.append(BASE32.charAt(ch)); bit = 0; ch = 0; }
        }
        return sb.toString();
    }

    public static Bounds decode(String hash) {
        double latMin = -90, latMax = 90, lonMin = -180, lonMax = 180;
        boolean evenBit = true;
        for (char c : hash.toCharArray()) {
            int idx = BASE32.indexOf(c);
            if (idx < 0) throw new IllegalArgumentException("not a geohash: " + hash);
            for (int mask = 16; mask > 0; mask >>= 1) {
                boolean one = (idx & mask) != 0;
                if (evenBit) { double mid = (lonMin + lonMax) / 2; if (one) lonMin = mid; else lonMax = mid; }
                else { double mid = (latMin + latMax) / 2; if (one) latMin = mid; else latMax = mid; }
                evenBit = !evenBit;
            }
        }
        return new Bounds(latMin, latMax, lonMin, lonMax);
    }

    /** All cells within {@code rings} steps of this one (rings = 1 gives the 3 x 3 block), including itself. */
    public static Set<String> block(String hash, int rings) {
        Bounds b = decode(hash);
        Set<String> out = new LinkedHashSet<>();
        for (int dy = -rings; dy <= rings; dy++) {
            double lat = b.centerLat() + dy * b.height();
            if (lat < -90 || lat > 90) continue;                       // beyond a pole: no such cell
            for (int dx = -rings; dx <= rings; dx++) {
                double lon = b.centerLon() + dx * b.width();
                if (lon > 180) lon -= 360;
                if (lon < -180) lon += 360;                            // across the date line
                out.add(encode(lat, lon, hash.length()));
            }
        }
        return out;
    }
}
