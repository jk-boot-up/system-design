package com.jkbootup.maps.core.traffic;

import com.jkbootup.maps.core.city.RoadGraph;

import java.util.Set;

/** Turns speeds into travel times for one moment: usual speed of the hour, pulled towards the measured one, and closed roads. */
public final class WeightModel {
    private WeightModel() {}

    /** @param live null for a departure far from now, where today's jams say nothing */
    public static int[] weights(RoadGraph g, SpeedProfile usual, LiveSpeeds live, Set<Integer> closed, long atMillis) {
        int[] w = new int[g.edges];
        for (int e = 0; e < g.edges; e++) w[e] = g.travelMillis(e, speed(usual, live, e, atMillis, live == null ? 0 : live.trust(e, atMillis)));
        for (int e : closed) w[e] = RoadGraph.CLOSED;
        return w;
    }

    static double speed(SpeedProfile usual, LiveSpeeds live, int edge, long atMillis, double trust) {
        double u = usual.kmhAt(edge, atMillis);
        return trust <= 0 ? u : trust * live.kmh(edge) + (1 - trust) * u;
    }
}
