package com.jkbootup.maps.core.sim;

import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.RoadClass;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.traffic.SpeedProfile;

import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The real world of the simulation: how fast each road is driven at each moment. Nothing in the navigation system may look at it; it only
 * learns about it through positions of vehicles. Speeds follow the hour (two rush hours on working days, stronger in the middle), a mood of
 * each part of the city that wanders over an hour or two, a fixed quirk of each road, and jams that are switched on by hand.
 */
public final class TrueTraffic {
    private static final double[] RUSH_DEPTH = {0.50, 0.55, 0.38, 0.15};
    private final RoadGraph g;
    private final float[] quirk;
    private final double[] phase = new double[64];
    private final Map<Integer, Double> jams = new ConcurrentHashMap<>();

    public TrueTraffic(City city, long seed) {
        g = city.graph();
        Random r = new Random(seed);
        quirk = new float[g.edges];
        for (int e = 0; e < g.edges; e++) quirk[e] = (float) (0.85 + 0.15 * r.nextDouble());
        for (int i = 0; i < phase.length; i++) phase[i] = r.nextDouble() * Math.PI * 2;
    }

    /** A road is driven at this share of its present speed; 1 removes the jam. */
    public void jam(int edge, double factor) { if (factor >= 1) jams.remove(edge); else jams.put(edge, factor); }
    public Map<Integer, Double> jams() { return jams; }

    public double kmh(int edge, long atMillis) {
        double hour = Math.floorMod(atMillis, 86_400_000L) / 3_600_000.0;
        boolean working = SpeedProfile.slot(atMillis) < 120;
        double k = usual(edge, hour, working) * mood(edge, atMillis);
        Double jam = jams.get(edge);
        return Math.max(2, jam == null ? k : k * jam);
    }

    private double usual(int edge, double hour, boolean working) {
        double rush = Math.max(bell(hour, 8.25, 1.0), bell(hour, 17.5, 1.4)) * (working ? 1 : 0.25);
        double fromCentre = Math.hypot(g.x[g.from[edge]], g.y[g.from[edge]]) / 10_000;
        double depth = RUSH_DEPTH[g.roadClass[edge]] * Math.max(0.35, 1.15 - 0.6 * fromCentre);
        return RoadClass.of(g.roadClass[edge]).freeKmh * quirk[edge] * (1 - depth * rush);
    }

    private static double bell(double h, double middle, double width) { double z = (h - middle) / width; return Math.exp(-0.5 * z * z); }

    /** One of 16 squares of the city is faster or slower than usual for a while. */
    private double mood(int edge, long at) {
        int cx = (int) Math.max(0, Math.min(3, g.x[g.from[edge]] / 5_000 + 2)), cy = (int) Math.max(0, Math.min(3, g.y[g.from[edge]] / 5_000 + 2)), c = cy * 4 + cx;
        double m = at / 60_000.0;
        return 1 + 0.16 * Math.sin(m * 2 * Math.PI / 97 + phase[c]) + 0.12 * Math.sin(m * 2 * Math.PI / 61 + phase[16 + c]);
    }

    /** What many weeks of measuring would give: the usual speeds, without the moods and jams of any one day. */
    public SpeedProfile longTermProfile() {
        byte[][] rows = new byte[SpeedProfile.SLOTS][g.edges];
        for (int s = 0; s < rows.length; s++) for (int e = 0; e < g.edges; e++) rows[s][e] = (byte) Math.max(1, Math.round(usual(e, s % 24 + 0.5, s < 120)));
        return new SpeedProfile(rows);
    }
}
