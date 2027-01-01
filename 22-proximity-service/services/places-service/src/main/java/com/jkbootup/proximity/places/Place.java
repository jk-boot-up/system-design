package com.jkbootup.proximity.places;

import com.jkbootup.proximity.geo.LatLng;
import com.jkbootup.proximity.geo.Point;
import com.jkbootup.proximity.world.World;

/** A place as the interface shows it. */
public record Place(long id, String name, String category, double lat, double lng, int version) {
    public Point toPoint() { return new Point(id, lat, lng, World.CATEGORIES.indexOf(category), version); }

    /** What an owner sends. The constructor is the validation, so an invalid draft does not exist. */
    public record Draft(String name, String category, Double lat, Double lng) {
        public Draft {
            if (name == null || name.isBlank() || name.length() > 120) throw new IllegalArgumentException("name must have 1 to 120 characters");
            if (!World.CATEGORIES.contains(category)) throw new IllegalArgumentException("category must be one of " + World.CATEGORIES);
            if (lat == null || lng == null) throw new IllegalArgumentException("lat and lng are required");
            new LatLng(lat, lng);                                         // refuses what is not on the globe
        }

        boolean describes(Place p) { return p.name().equals(name) && p.category().equals(category) && p.lat() == lat && p.lng() == lng; }
    }
}
