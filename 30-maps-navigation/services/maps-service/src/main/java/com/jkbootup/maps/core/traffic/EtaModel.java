package com.jkbootup.maps.core.traffic;

import com.jkbootup.maps.core.city.RoadGraph;

/**
 * Says when a route arrives. The route was chosen with the speeds of one moment; the arrival is computed by driving it in thought: each road is
 * priced at the time it will be reached. What is measured now is a good guess for the next minutes and a poor one for the far end of the trip,
 * so its influence fades with the time until the road is reached and the usual speed of that hour takes over.
 */
public final class EtaModel {
    /** After this time ahead, the present speed counts for 1/e. */
    public static final double FADE_MILLIS = 35 * 60_000;

    private final RoadGraph g;
    private final SpeedProfile usual;

    public EtaModel(RoadGraph g, SpeedProfile usual) {
        this.g = g;
        this.usual = usual;
    }

    /** @param share the share of the first and last road that is really driven */
    public double millis(int[] edges, double firstShare, double lastShare, LiveSpeeds live, long departMillis, long nowMillis) {
        double t = 0;
        for (int i = 0; i < edges.length; i++) {
            int e = edges[i];
            double share = i == 0 && i == edges.length - 1 ? Math.max(0, firstShare + lastShare - 1) : i == 0 ? firstShare : i == edges.length - 1 ? lastShare : 1;
            t += share * driveMillis(e, live, departMillis + (long) t, nowMillis);
        }
        return t;
    }

    public double driveMillis(int e, LiveSpeeds live, long at, long now) {
        double ahead = Math.max(0, at - now), trust = live == null ? 0 : live.trust(e, now) * Math.exp(-ahead / FADE_MILLIS);
        return g.metres[e] * 3600 / Math.max(1, WeightModel.speed(usual, live, e, at, trust));
    }
}
