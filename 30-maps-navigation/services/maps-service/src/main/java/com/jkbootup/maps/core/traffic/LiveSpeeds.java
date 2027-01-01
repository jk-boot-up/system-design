package com.jkbootup.maps.core.traffic;

import com.jkbootup.maps.core.city.RoadGraph;

import java.util.Collection;

/** The newest speeds of all regions laid side by side. Immutable; a new one is made when a region reports. */
public final class LiveSpeeds {
    /** After this time measured speeds are not used at all. */
    public static final long USELESS_AFTER_MILLIS = 15 * 60_000;
    private static final double AGE_HALF_LIFE_MILLIS = 5 * 60_000;

    private final byte[] kmh, vehicles;
    private final long[] edgeAt;         // per region
    private final byte[] region;
    public final long newestMillis;
    public final int roads;

    public LiveSpeeds(RoadGraph g, byte[] region, Collection<RegionSpeeds> all) {
        kmh = new byte[g.edges];
        vehicles = new byte[g.edges];
        this.region = new byte[g.edges];
        for (int e = 0; e < g.edges; e++) this.region[e] = region[g.from[e]];
        edgeAt = new long[256];
        long newest = 0;
        int n = 0;
        for (RegionSpeeds s : all) {
            edgeAt[s.region()] = s.atMillis();
            newest = Math.max(newest, s.atMillis());
            for (int i = 0; i < s.edges().length; i++) { kmh[s.edges()[i]] = s.kmh()[i]; vehicles[s.edges()[i]] = s.vehicles()[i]; n++; }
        }
        newestMillis = newest;
        roads = n;
    }

    public int kmh(int edge) { return kmh[edge]; }

    /**
     * How much the measured speed counts against the usual one, from 0 to 1. More vehicles raise it; age lowers it, so when the traffic feed
     * stops, answers slide back to the usual speeds instead of showing yesterday's jam or failing.
     */
    public double trust(int edge, long nowMillis) {
        int n = vehicles[edge];
        if (n == 0) return 0;
        long age = Math.max(0, nowMillis - edgeAt[region[edge]]);
        return age > USELESS_AFTER_MILLIS ? 0 : n / (n + 1.0) * Math.pow(0.5, age / AGE_HALF_LIFE_MILLIS);
    }
}
