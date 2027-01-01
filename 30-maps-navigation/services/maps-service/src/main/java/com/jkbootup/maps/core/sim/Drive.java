package com.jkbootup.maps.core.sim;

import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.match.HmmMatcher;

import java.util.Random;

/** A simulated vehicle on its route: it moves at the true speed and reports positions with the error of a phone. */
public final class Drive {
    private final RoadGraph g;
    private final TrueTraffic truth;
    private final int[] route;
    private final Random random;
    private final double noise;
    private int at;
    private double along;
    private long now;

    public Drive(RoadGraph g, TrueTraffic truth, int[] route, long startMillis, double noise, Random random) {
        this.g = g;
        this.truth = truth;
        this.route = route;
        this.now = startMillis;
        this.noise = noise;
        this.random = random;
    }

    /** @return false once the vehicle has arrived; then {@link #now()} is the moment of arrival */
    public boolean advance(long millis) {
        double left = millis;
        while (at < route.length) {
            double perMetre = 3600 / truth.kmh(route[at], now), need = (g.metres[route[at]] - along) * perMetre;
            if (need > left) { along += left / perMetre; now += (long) left; return true; }
            left -= need;
            now += (long) need;
            at++;
            along = 0;
        }
        return false;
    }

    public boolean arrived() { return at >= route.length; }
    public int edge() { return route[Math.min(at, route.length - 1)]; }
    public long now() { return now; }

    public HmmMatcher.Point position() {
        int e = edge();
        double t = arrived() ? 1 : along / g.metres[e];
        double x = g.x[g.from[e]] + t * (g.x[g.to[e]] - g.x[g.from[e]]), y = g.y[g.from[e]] + t * (g.y[g.to[e]] - g.y[g.from[e]]);
        return new HmmMatcher.Point(x + random.nextGaussian() * noise, y + random.nextGaussian() * noise, now);
    }
}
