package com.jkbootup.proximity.geo;

import java.util.List;

final class Rings {
    private Rings() {}

    static List<LatLng> of(GeoBox b) {
        return List.of(new LatLng(b.south(), b.west()), new LatLng(b.south(), b.east()), new LatLng(b.north(), b.east()), new LatLng(b.north(), b.west()));
    }
}
