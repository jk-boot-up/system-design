package com.jkbootup.maps.core;

import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.match.*;
import com.jkbootup.maps.core.route.Dijkstra;
import com.jkbootup.maps.core.sim.Drive;
import com.jkbootup.maps.core.sim.TrueTraffic;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class MatchingTest {
    private static final long MONDAY_NOON = 1_767_614_400_000L;
    private final RoadGraph g = TestCity.CITY.graph();
    private final SegmentGrid grid = new SegmentGrid(g);
    private final HmmMatcher matcher = new HmmMatcher(g, grid);
    private final TrueTraffic truth = new TrueTraffic(TestCity.CITY, 3);

    private record Trace(List<HmmMatcher.Point> points, List<Integer> edges, int[] route) {}

    private Trace drive(int from, int to, double noise, long seed) {
        int[] route = Dijkstra.plain(g, g.freeFlowWeights()).route(from, to, false).edges();
        Drive d = new Drive(g, truth, route, MONDAY_NOON, noise, new Random(seed));
        List<HmmMatcher.Point> points = new ArrayList<>();
        List<Integer> edges = new ArrayList<>();
        while (d.advance(2_000)) { points.add(d.position()); edges.add(d.edge()); }
        return new Trace(points, edges, route);
    }

    @Test
    void the_grid_finds_the_same_nearest_road_as_a_full_scan() {
        Random r = new Random(1);
        for (int i = 0; i < 200; i++) {
            double x = (r.nextDouble() - 0.5) * 6_000, y = (r.nextDouble() - 0.5) * 6_000, best = Double.MAX_VALUE;
            for (int e = 0; e < g.edges; e++) best = Math.min(best, grid.project(e, x, y).distance());
            SegmentGrid.Spot s = grid.nearest(x, y, 3_000);
            assertThat(s.distance()).isEqualTo(best);
        }
    }

    @Test
    void without_noise_every_position_is_put_on_its_road() {
        Trace t = drive(5, g.nodes - 5, 0, 1);
        List<HmmMatcher.Matched> m = matcher.match(t.points);
        int right = 0;
        for (int i = 0; i < m.size(); i++) if (m.get(i).edge() == t.edges.get(i)) right++;
        assertThat(right / (double) m.size()).isGreaterThan(0.97);
    }

    @Test
    void with_noise_the_series_is_judged_better_than_the_nearest_road() {
        int right = 0, nearest = 0, all = 0;
        Random r = new Random(2);
        for (int k = 0; k < 25; k++) {
            Trace t = drive(r.nextInt(g.nodes), r.nextInt(g.nodes), 10, k);
            List<HmmMatcher.Matched> m = matcher.match(t.points);
            for (int i = 0; i < m.size(); i++) {
                all++;
                if (m.get(i) != null && m.get(i).edge() == t.edges.get(i)) right++;
                if (grid.nearest(t.points.get(i).x(), t.points.get(i).y(), 200).edge() == t.edges.get(i)) nearest++;
            }
        }
        System.out.printf("map matching over %d positions with 10 m noise: series %.1f %%, nearest road %.1f %%%n", all, 100.0 * right / all, 100.0 * nearest / all);
        assertThat(right / (double) all).isGreaterThan(0.85);
        assertThat(nearest / (double) all).isLessThan(0.65);
    }

    @Test
    void a_jump_across_the_city_starts_a_new_series() {
        Trace a = drive(5, g.nodes / 2, 3, 1), b = drive(g.nodes - 5, g.nodes / 2, 3, 2);
        List<HmmMatcher.Point> both = new ArrayList<>(a.points.subList(0, 6));
        both.addAll(b.points.subList(0, 6));
        List<HmmMatcher.Matched> m = matcher.match(both);
        assertThat(m.get(0).starts()).isTrue();
        assertThat(m.get(6).starts()).isTrue();
        assertThat(m.stream().filter(HmmMatcher.Matched::starts).count()).isEqualTo(2);
    }

    @Test
    void positions_far_from_any_road_are_left_out() {
        List<HmmMatcher.Matched> m = matcher.match(List.of(new HmmMatcher.Point(90_000, 90_000, 0)));
        assertThat(m).containsExactly((HmmMatcher.Matched) null);
    }

    private Map<Integer, double[]> observe(List<HmmMatcher.Point> points) {
        VehicleTracker tracker = new VehicleTracker(g, 77);
        Map<Integer, double[]> byEdge = new HashMap<>();
        for (HmmMatcher.Point p : points) for (Observation o : tracker.add(p, matcher)) {
            double[] s = byEdge.computeIfAbsent(o.edge(), k -> new double[2]);
            s[0] += o.metres();
            s[1] += o.millis();
        }
        return byEdge;
    }

    @Test
    void the_measured_speed_is_close_to_the_true_speed() {
        double truthTime = 0, measuredTime = 0;
        for (int k = 0; k < 10; k++) {
            Trace t = drive(10 + k * 7, g.nodes - 10 - k * 11, 8, k);
            for (var e : observe(t.points).entrySet()) {
                if (e.getValue()[0] < 30) continue;
                measuredTime += e.getValue()[1];
                truthTime += e.getValue()[0] * 3600 / truth.kmh(e.getKey(), MONDAY_NOON);
            }
        }
        assertThat(measuredTime / truthTime).isBetween(0.9, 1.1);
    }

    @Test
    void a_car_in_a_jam_is_seen_before_it_leaves_the_road() {
        Trace t = drive(5, g.nodes - 5, 0, 1);
        int slow = t.route[t.route.length / 2];
        truth.jam(slow, 0.1);
        try {
            Trace jammed = drive(5, g.nodes - 5, 6, 1);
            double[] s = observe(jammed.points).get(slow);
            double kmh = s[0] * 3600 / s[1];
            assertThat(kmh).isBetween(0.4 * truth.kmh(slow, MONDAY_NOON), 2.5 * truth.kmh(slow, MONDAY_NOON));
        } finally {
            truth.jam(slow, 1);
        }
    }

    @Test
    void a_standing_car_does_not_seem_to_drive() {
        Random r = new Random(8);
        int e = g.head[200];
        double x = (g.x[g.from[e]] + g.x[g.to[e]]) / 2, y = (g.y[g.from[e]] + g.y[g.to[e]]) / 2;
        List<HmmMatcher.Point> points = new ArrayList<>();
        for (int i = 0; i < 60; i++) points.add(new HmmMatcher.Point(x + r.nextGaussian() * 5, y + r.nextGaussian() * 5, 1_000L + i * 2_000));
        double metres = 0, millis = 0;
        for (double[] s : observe(points).values()) { metres += s[0]; millis += s[1]; }
        assertThat(metres * 3600 / millis).isLessThan(6);
    }

    @Test
    void repeated_and_late_positions_change_nothing() {
        Trace t = drive(5, g.nodes - 5, 6, 4);
        List<HmmMatcher.Point> twice = new ArrayList<>();
        for (int i = 0; i < t.points.size(); i++) { twice.add(t.points.get(i)); twice.add(t.points.get(i)); if (i > 3) twice.add(t.points.get(i - 3)); }
        Map<Integer, double[]> a = observe(t.points), b = observe(twice);
        assertThat(b.keySet()).isEqualTo(a.keySet());
        a.forEach((e, s) -> assertThat(b.get(e)).containsExactly(s));
    }

    @Test
    void a_position_that_no_car_could_reach_is_ignored() {
        VehicleTracker tracker = new VehicleTracker(g, 1);
        tracker.add(new HmmMatcher.Point(0, 0, 1_000), matcher);
        tracker.add(new HmmMatcher.Point(9_000, 0, 3_000), matcher);
        assertThat(tracker.newestMillis()).isEqualTo(1_000);
    }
}
