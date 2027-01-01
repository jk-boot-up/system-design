package com.jkbootup.proximity.geo;

/**
 * What an index stores: 40 bytes in a 64-bit JVM with compressed references. {@code tag} is the category, so a filter needs no lookup outside
 * the index. {@code version} becomes part of the cache key of the details.
 */
public record Point(long id, double lat, double lng, int tag, int version) {
    public static Point of(long id, double lat, double lng) { return new Point(id, lat, lng, 0, 1); }
}
