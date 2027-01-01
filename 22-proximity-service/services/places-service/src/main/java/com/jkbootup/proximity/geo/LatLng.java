package com.jkbootup.proximity.geo;

/** A position in degrees. The constructor is the one place that rejects impossible coordinates. */
public record LatLng(double lat, double lng) {
    public LatLng {
        // Written so that NaN fails too: every comparison with NaN is false.
        if (!(lat >= -90 && lat <= 90)) throw new IllegalArgumentException("latitude must be between -90 and 90");
        if (!(lng >= -180 && lng <= 180)) throw new IllegalArgumentException("longitude must be between -180 and 180");
    }
}
