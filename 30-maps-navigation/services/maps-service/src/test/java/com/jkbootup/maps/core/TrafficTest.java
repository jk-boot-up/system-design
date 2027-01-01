package com.jkbootup.maps.core;

import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.match.Observation;
import com.jkbootup.maps.core.route.CustomizableHierarchy;
import com.jkbootup.maps.core.route.NestedDissection;
import com.jkbootup.maps.core.sim.Drive;
import com.jkbootup.maps.core.sim.TrueTraffic;
import com.jkbootup.maps.core.traffic.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class TrafficTest {
    private static final long NOW = Instant.parse("2026-01-05T08:15:00Z").toEpochMilli();      // a Monday morning
    private final RoadGraph g = TestCity.CITY.graph();
    private final TrueTraffic truth = new TrueTraffic(TestCity.CITY, 3);
    private final SpeedProfile usual = truth.longTermProfile();
    private final byte[] region = TestCity.HIERARCHY.dissection.region;

    private static Observation seen(long vehicle, int edge, long at, double metres, int millis) { return new Observation(vehicle, edge, at, metres, millis); }

    @Test
    void speed_is_all_metres_over_all_time() {
        RegionAggregator a = new RegionAggregator(0, "x");
        a.add(seen(1, 9, NOW, 100, 10_000));       // 36 km/h
        a.add(seen(2, 9, NOW, 100, 90_000));       // 4 km/h
        RegionSpeeds s = a.speeds(NOW);
        assertThat(s.edges()).containsExactly(9);
        assertThat(s.kmh()[0]).isEqualTo((byte) 7);         // 200 m in 100 s, not the mean 20
        assertThat(s.vehicles()[0]).isEqualTo((byte) 2);
    }

    @Test
    void one_vehicle_alone_is_not_published() {
        RegionAggregator a = new RegionAggregator(0, "x");
        for (int i = 0; i < 5; i++) a.add(seen(1, 9, NOW + i * 10_000, 100, 10_000));
        assertThat(a.speeds(NOW + 50_000).edges()).isEmpty();
    }

    @Test
    void the_same_observations_in_any_order_and_any_number_give_the_same_speeds() {
        Random r = new Random(1);
        List<Observation> all = new ArrayList<>();
        for (int i = 0; i < 3_000; i++) all.add(seen(r.nextInt(80), r.nextInt(40), NOW - r.nextInt(200_000), 20 + r.nextInt(100), 1_000 + r.nextInt(20_000)));
        RegionAggregator once = new RegionAggregator(0, "x"), shuffled = new RegionAggregator(0, "x");
        all.forEach(once::add);
        List<Observation> again = new ArrayList<>(all);
        again.addAll(all.subList(0, 1_500));
        Collections.shuffle(again, r);
        again.forEach(shuffled::add);
        RegionSpeeds a = once.speeds(NOW), b = shuffled.speeds(NOW);
        assertThat(b.edges()).isEqualTo(a.edges());
        assertThat(b.vehicles()).isEqualTo(a.vehicles());
        for (int i = 0; i < a.kmh().length; i++) assertThat((int) b.kmh()[i]).isCloseTo(a.kmh()[i], within(1));    // a sum of doubles may round differently
    }

    @Test
    void a_new_jam_outvotes_the_free_road_of_a_few_minutes_ago() {
        RegionAggregator a = new RegionAggregator(0, "x");
        for (int v = 0; v < 10; v++) a.add(seen(v, 9, NOW - 240_000, 200, 12_000));      // 60 km/h
        assertThat((int) a.speeds(NOW - 200_000).kmh()[0]).isEqualTo(60);
        for (int v = 20; v < 24; v++) a.add(seen(v, 9, NOW - 5_000, 50, 36_000));        // 5 km/h
        assertThat((int) a.speeds(NOW).kmh()[0]).isLessThan(15);
    }

    @Test
    void observations_outside_the_window_are_dropped_and_forgotten() {
        RegionAggregator a = new RegionAggregator(0, "x");
        a.add(seen(1, 9, NOW, 100, 10_000));
        assertThat(a.add(seen(2, 9, NOW - RegionAggregator.WINDOW_MILLIS - 60_000, 100, 10_000))).isFalse();
        a.speeds(NOW + RegionAggregator.WINDOW_MILLIS + 60_000);
        assertThat(a.roadsHeld()).isZero();
    }

    private LiveSpeeds live(int edge, int kmh, int vehicles, long at) {
        int r = region[g.from[edge]];
        return new LiveSpeeds(g, region, List.of(new RegionSpeeds(r, "x", at, new int[] {edge}, new byte[] {(byte) kmh}, new byte[] {(byte) vehicles})));
    }

    @Test
    void more_vehicles_are_trusted_more_and_old_news_less() {
        LiveSpeeds few = live(9, 10, 2, NOW), many = live(9, 10, 20, NOW);
        assertThat(many.trust(9, NOW)).isGreaterThan(few.trust(9, NOW)).isGreaterThan(0.9);
        assertThat(many.trust(9, NOW + 300_000)).isCloseTo(many.trust(9, NOW) / 2, within(1e-9));
        assertThat(many.trust(9, NOW + LiveSpeeds.USELESS_AFTER_MILLIS + 1)).isZero();
        assertThat(many.trust(10, NOW)).isZero();
    }

    @Test
    void when_the_feed_stops_the_weights_slide_back_to_the_usual_ones() {
        LiveSpeeds l = live(9, 3, 20, NOW);
        int fresh = WeightModel.weights(g, usual, l, Set.of(), NOW)[9], later = WeightModel.weights(g, usual, l, Set.of(), NOW + 600_000)[9];
        long end = NOW + LiveSpeeds.USELESS_AFTER_MILLIS + 1;
        assertThat(later).isLessThan(fresh);
        assertThat(WeightModel.weights(g, usual, l, Set.of(), end)).isEqualTo(WeightModel.weights(g, usual, null, Set.of(), end));
    }

    @Test
    void a_closed_road_is_never_used() {
        int[] w = WeightModel.weights(g, usual, null, Set.of(), NOW);
        var before = TestCity.HIERARCHY.customize(w).query().route(5, g.nodes - 5, false);
        int closed = before.edges()[before.edges().length / 2];
        var after = TestCity.HIERARCHY.customize(WeightModel.weights(g, usual, null, Set.of(closed), NOW)).query().route(5, g.nodes - 5, false);
        assertThat(after.edges()).doesNotContain(closed);
        assertThat(after.millis()).isGreaterThan(before.millis());
    }

    @Test
    void the_usual_speed_changes_smoothly_through_the_hour_and_the_week() {
        assertThat(SpeedProfile.slot(NOW)).isEqualTo(8);
        assertThat(SpeedProfile.slot(Instant.parse("2026-01-11T23:59:00Z").toEpochMilli())).isEqualTo(167);
        for (int m = 0; m < 7 * 24 * 60; m += 7) {
            double a = usual.kmhAt(3, NOW + m * 60_000L), b = usual.kmhAt(3, NOW + (m + 1) * 60_000L);
            assertThat(Math.abs(a - b)).isLessThan(1.5);
        }
    }

    @Test
    void rush_hour_is_slower_than_night() {
        long night = Instant.parse("2026-01-05T03:00:00Z").toEpochMilli();
        var path = TestCity.HIERARCHY.customize(WeightModel.weights(g, usual, null, Set.of(), NOW)).query().route(5, g.nodes - 5, false).edges();
        EtaModel eta = new EtaModel(g, usual);
        assertThat(eta.millis(path, 1, 1, null, NOW, NOW)).isGreaterThan(1.25 * eta.millis(path, 1, 1, null, night, night));
    }

    @Test
    void only_the_driven_part_of_the_outer_roads_counts() {
        EtaModel eta = new EtaModel(g, usual);
        int e = g.head[50];
        double whole = eta.millis(new int[] {e}, 1, 1, null, NOW, NOW);
        assertThat(eta.millis(new int[] {e}, 0.75, 0.5, null, NOW, NOW)).isCloseTo(whole / 4, within(1.0));
    }

    /**
     * The experiment behind the arrival-time decision. True trips are driven through a true, wandering traffic; four models predict them at
     * departure. All of them choose nothing: the route is the same, only the prediction differs.
     */
    @Test
    void the_blend_predicts_arrivals_best() {
        Random r = new Random(11);
        EtaModel eta = new EtaModel(g, usual);
        String[] models = {"free flow", "usual speeds", "speeds of now, frozen", "blend"};
        double[] error = new double[4];
        List<Double> blendErrors = new ArrayList<>();
        int trips = 0;
        while (trips < 400) {
            long depart = NOW - 3_600_000 + (long) (r.nextDouble() * 5 * 86_400_000L);
            // What the traffic service would know: every road measured with some error.
            LiveSpeeds live = measured(depart, r);
            int[] w = WeightModel.weights(g, usual, live, Set.of(), depart);
            CustomizableHierarchy.Metric.Query q = TestCity.HIERARCHY.customize(w).query();
            for (int k = 0; k < 8; k++) {
                int[] path = q.route(r.nextInt(g.nodes), r.nextInt(g.nodes), false).edges();
                if (path.length < 40) continue;
                Drive d = new Drive(g, truth, path, depart, 0, r);
                while (d.advance(1_000));
                double actual = d.now() - depart, free = 0, frozen = 0;
                for (int e : path) { free += g.travelMillis(e, g.classOf(e).freeKmh); frozen += g.travelMillis(e, live.kmh(e)); }
                double[] said = {free, eta.millis(path, 1, 1, null, depart, depart), frozen, eta.millis(path, 1, 1, live, depart, depart)};
                for (int m = 0; m < 4; m++) error[m] += Math.abs(said[m] - actual) / actual;
                blendErrors.add((said[3] - actual) / actual);
                trips++;
            }
        }
        for (int m = 0; m < 4; m++) System.out.printf("arrival error, %s: %.1f %%%n", models[m], 100 * error[m] / trips);
        Collections.sort(blendErrors);
        System.out.printf("blend: 10th percentile %.1f %%, 90th percentile %.1f %%%n", 100 * blendErrors.get(trips / 10), 100 * blendErrors.get(trips * 9 / 10));
        assertThat(error[3]).isLessThan(error[0]).isLessThan(error[1]);
        assertThat(error[3] / trips).isLessThan(0.08);
    }

    private LiveSpeeds measured(long at, Random r) {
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
            all.add(new RegionSpeeds(k, "x", at, java.util.Arrays.copyOf(edges, c), java.util.Arrays.copyOf(kmh, c), java.util.Arrays.copyOf(n, c)));
        }
        return new LiveSpeeds(g, region, all);
    }
}
