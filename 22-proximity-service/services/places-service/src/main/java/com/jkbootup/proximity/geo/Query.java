package com.jkbootup.proximity.geo;

/** Everything within {@code radius} metres of {@code centre}, nearest first, at most {@code limit}. {@code tag} -1 means every category. */
public record Query(LatLng centre, double radius, int limit, int tag) {
    public static final int ANY = -1;

    public Query {
        if (!(radius > 0)) throw new IllegalArgumentException("radius must be positive");
        if (limit < 1) throw new IllegalArgumentException("limit must be at least 1");
    }

    public static Query of(double lat, double lng, double radius) { return new Query(new LatLng(lat, lng), radius, Integer.MAX_VALUE, ANY); }

    Query withRadius(double r) { return new Query(centre, r, limit, tag); }
}
