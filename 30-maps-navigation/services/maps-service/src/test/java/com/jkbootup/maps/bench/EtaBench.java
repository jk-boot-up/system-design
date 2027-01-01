package com.jkbootup.maps.bench;

import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.CityGenerator;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.route.CustomizableHierarchy;
import com.jkbootup.maps.core.route.NestedDissection;
import com.jkbootup.maps.core.sim.Drive;
import com.jkbootup.maps.core.sim.TrueTraffic;
import com.jkbootup.maps.core.traffic.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** How well four models predict arrivals in the full city, by length of trip, at the hours when speeds change most. */
public final class EtaBench {
    static void main() {
        City city = CityGenerator.generate();
        RoadGraph g = city.graph();
        CustomizableHierarchy h = CustomizableHierarchy.build(g);
        TrueTraffic truth = new TrueTraffic(city, 3);
        SpeedProfile usual = truth.longTermProfile();
        EtaModel eta = new EtaModel(g, usual);
        Random r = new Random(5);
        long monday = 1_767_571_200_000L;          // 2026-01-05 00:00 UTC
        int[] limits = {10, 20, 30, 60};
        double[][] error = new double[4][4];
        int[] trips = new int[4];
        List<Double> blend = new ArrayList<>();
        for (int round = 0; round < 60; round++) {
            long depart = monday + r.nextInt(5) * 86_400_000L + (long) ((r.nextBoolean() ? 6.5 + 3 * r.nextDouble() : 15.5 + 4 * r.nextDouble()) * 3_600_000);
            LiveSpeeds live = measured(g, h.dissection.region, truth, depart, r);
            var q = h.customize(WeightModel.weights(g, usual, live, Set.of(), depart)).query();
            for (int k = 0; k < 40; k++) {
                int[] path = q.route(r.nextInt(g.nodes), r.nextInt(g.nodes), false).edges();
                if (path.length < 15) continue;
                Drive d = new Drive(g, truth, path, depart, 0, r);
                while (d.advance(5_000));
                double actual = d.now() - depart, free = 0, frozen = 0;
                for (int e : path) { free += g.travelMillis(e, g.classOf(e).freeKmh); frozen += g.travelMillis(e, live.kmh(e)); }
                double[] said = {free, eta.millis(path, 1, 1, null, depart, depart), frozen, eta.millis(path, 1, 1, live, depart, depart)};
                int b = 0;
                while (b < 3 && actual > limits[b] * 60_000L) b++;
                trips[b]++;
                for (int m = 0; m < 4; m++) error[b][m] += Math.abs(said[m] - actual) / actual;
                blend.add((said[3] - actual) / actual);
            }
        }
        System.out.printf("%-16s %6s %10s %10s %10s %10s%n", "trip", "count", "free flow", "usual", "frozen", "blend");
        String[] names = {"up to 10 min", "10 to 20 min", "20 to 30 min", "over 30 min"};
        for (int b = 0; b < 4; b++) System.out.printf("%-16s %6d %9.1f%% %9.1f%% %9.1f%% %9.1f%%%n", names[b], trips[b], 100 * error[b][0] / trips[b], 100 * error[b][1] / trips[b], 100 * error[b][2] / trips[b], 100 * error[b][3] / trips[b]);
        blend.sort(null);
        System.out.printf("blend error percentiles: p10 %.1f%%, p50 %.1f%%, p90 %.1f%%%n", 100 * blend.get(blend.size() / 10), 100 * blend.get(blend.size() / 2), 100 * blend.get(blend.size() * 9 / 10));
    }

    private static LiveSpeeds measured(RoadGraph g, byte[] region, TrueTraffic truth, long at, Random r) {
        List<RegionSpeeds> all = new ArrayList<>();
        for (int k = 0; k < NestedDissection.REGIONS; k++) {
            int[] edges = new int[g.edges];
            byte[] kmh = new byte[g.edges], n = new byte[g.edges];
            int c = 0;
            for (int e = 0; e < g.edges; e++) if (region[g.from[e]] == k) {
                edges[c] = e;
                kmh[c] = (byte) Math.max(1, Math.min(127, truth.kmh(e, at) * (1 + 0.08 * r.nextGaussian())));
                n[c++] = 6;
            }
            all.add(new RegionSpeeds(k, "x", at, Arrays.copyOf(edges, c), Arrays.copyOf(kmh, c), Arrays.copyOf(n, c)));
        }
        return new LiveSpeeds(g, region, all);
    }
}
