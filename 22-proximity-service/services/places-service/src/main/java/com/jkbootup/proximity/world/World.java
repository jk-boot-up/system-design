package com.jkbootup.proximity.world;

import com.jkbootup.proximity.geo.LatLng;
import com.jkbootup.proximity.geo.Sphere;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

/**
 * An invented set of places, always the same for the same seed. All names are made up; the coordinates only pick spots on the globe that are
 * hard in different ways: a dense city, a small town, a desert, a city cut by the 180th meridian and a station close to the pole.
 */
public final class World {
    public static final List<String> CATEGORIES = List.of("cafe", "restaurant", "pharmacy", "fuel", "grocery", "park", "museum", "repair");

    /** @param share part of all places, in thousandths; {@code spread} is the standard deviation of the distance from the centre in metres */
    public record Region(String name, LatLng centre, int share, double spread) {}

    public static final Region VELMORA = new Region("Velmora", new LatLng(48.20, 11.60), 350, 3_500);         // the dense city
    public static final Region TARNWICK = new Region("Tarnwick", new LatLng(-33.40, 18.90), 60, 6_000);
    public static final Region LANTERN_REACH = new Region("Lantern Reach", new LatLng(-16.80, 179.99), 40, 5_000);   // both sides of the 180th meridian
    public static final Region FROSTHOLM = new Region("Frostholm", new LatLng(89.60, 20.00), 5, 20_000);     // close enough to put places around the pole
    public static final Region SAHL_EMPTY = new Region("Sahl Desert", new LatLng(23.50, 12.00), 1, 180_000);  // almost nothing

    public static final List<Region> REGIONS = List.of(VELMORA, TARNWICK, LANTERN_REACH, FROSTHOLM, SAHL_EMPTY,
        new Region("Orsava", new LatLng(35.10, 136.20), 200, 9_000), new Region("Brightmere", new LatLng(41.30, -87.90), 120, 12_000),
        new Region("Calder Quay", new LatLng(-22.70, -43.60), 100, 8_000), new Region("Nembe Falls", new LatLng(6.40, 3.50), 80, 7_000));

    private static final String[] FIRST = {"Amber", "Birch", "Copper", "Dapple", "Ember", "Fern", "Granite", "Hazel", "Indigo", "Juniper", "Kestrel", "Lark", "Maple", "Nettle", "Olive", "Pebble"};
    private static final String[] SECOND = {"Bridge", "Corner", "Dock", "Field", "Gate", "Harbour", "Lane", "Market", "Orchard", "Square", "Terrace", "Yard"};

    public record Seed(String name, String category, double lat, double lng) {}

    private World() {}

    public static void generate(int count, long seed, Consumer<Seed> sink) {
        Random rnd = new Random(seed);
        for (int i = 0; i < count; i++) {
            Region r = pick(rnd.nextInt(1000));
            LatLng at = around(r, rnd);
            String category = CATEGORIES.get(rnd.nextInt(CATEGORIES.size()));
            String name = FIRST[rnd.nextInt(FIRST.length)] + " " + SECOND[rnd.nextInt(SECOND.length)] + " " + category;
            // Seven decimals are about a centimetre: rounding here keeps the value equal after a trip through text and the database.
            sink.accept(new Seed(name, category, round(at.lat()), round(at.lng())));
        }
    }

    /** A random place of the region: distance from the centre normally distributed, direction uniform. */
    public static LatLng around(Region r, Random rnd) {
        double east = rnd.nextGaussian() * r.spread(), north = rnd.nextGaussian() * r.spread();
        return Sphere.walk(r.centre(), Math.hypot(east, north), Math.toDegrees(Math.atan2(east, north)));
    }

    private static Region pick(int ticket) {
        for (Region r : REGIONS) {
            ticket -= r.share();
            if (ticket < 0) return r;
        }
        return VELMORA;                                                   // the shares add up to 956; the rest goes to the dense city
    }

    private static double round(double degrees) { return Math.round(degrees * 1e7) / 1e7; }
}
