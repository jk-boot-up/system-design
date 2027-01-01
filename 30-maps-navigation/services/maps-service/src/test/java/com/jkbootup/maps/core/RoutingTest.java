package com.jkbootup.maps.core;

import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.route.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/** Dijkstra is the yardstick: short enough to be believed. Everything faster must agree with it on every trip. */
class RoutingTest {
    private final RoadGraph g = TestCity.CITY.graph();

    /** Every road gets a random share of its speed, and one in fifty is closed. */
    private int[] randomWeights(long seed) {
        Random r = new Random(seed);
        int[] w = g.freeFlowWeights();
        for (int e = 0; e < w.length; e++) w[e] = r.nextInt(50) == 0 ? RoadGraph.CLOSED : (int) (w[e] * (1 + 4 * r.nextDouble()));
        return w;
    }

    private void checkPath(SearchResult r, int s, int t, int[] w) {
        int at = s, sum = 0;
        for (int e : r.edges()) { assertThat(g.from[e]).isEqualTo(at); at = g.to[e]; sum += w[e]; }
        assertThat(at).isEqualTo(t);
        assertThat(sum).isEqualTo(r.millis());
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4})
    void all_methods_find_the_same_time_and_a_real_path(long seed) {
        int[] w = seed == 1 ? g.freeFlowWeights() : randomWeights(seed);
        Router truth = Dijkstra.plain(g, w);
        List<Router> others = List.of(Dijkstra.aStar(g, w), new BidirectionalDijkstra(g, w), ContractionHierarchy.build(g, w).router(), TestCity.HIERARCHY.customize(w).query());
        Random r = new Random(seed);
        for (int i = 0; i < 300; i++) {
            int s = r.nextInt(g.nodes), t = r.nextInt(g.nodes);
            SearchResult expected = truth.route(s, t, false);
            for (Router o : others) {
                SearchResult got = o.route(s, t, i % 7 == 0);
                assertThat(got.millis()).as("%s from %d to %d", o.name(), s, t).isEqualTo(expected.millis());
                if (got.found()) checkPath(got, s, t, w);
            }
        }
    }

    @Test
    void the_faster_methods_look_at_fewer_junctions() {
        int[] w = g.freeFlowWeights();
        List<Router> routers = List.of(Dijkstra.plain(g, w), new BidirectionalDijkstra(g, w), Dijkstra.aStar(g, w), ContractionHierarchy.build(g, w).router());
        long[] settled = new long[routers.size()];
        Random r = new Random(5);
        for (int i = 0; i < 200; i++) {
            int s = r.nextInt(g.nodes), t = r.nextInt(g.nodes);
            for (int k = 0; k < settled.length; k++) settled[k] += routers.get(k).route(s, t, false).settled();
        }
        assertThat(settled[1]).isLessThan(settled[0]);
        assertThat(settled[2]).isLessThan(settled[0]);
        assertThat(settled[3] * 10).isLessThan(settled[0]);
    }

    @Test
    void new_traffic_needs_only_a_new_customization() {
        CustomizableHierarchy h = TestCity.HIERARCHY;
        int[] before = g.freeFlowWeights();
        CustomizableHierarchy.Metric old = h.customize(before);
        SearchResult r = old.query().route(10, g.nodes - 10, false);
        int[] after = before.clone();
        after[r.edges()[r.edges().length / 2]] = RoadGraph.CLOSED;
        SearchResult around = h.customize(after).query().route(10, g.nodes - 10, false);
        assertThat(around.millis()).isEqualTo(Dijkstra.plain(g, after).route(10, g.nodes - 10, false).millis()).isGreaterThan(r.millis());
        assertThat(old.query().route(10, g.nodes - 10, false).millis()).as("the old numbers are untouched").isEqualTo(r.millis());
    }

    @Test
    void a_start_in_the_middle_of_a_road_uses_the_better_end() {
        int[] w = randomWeights(9);
        CustomizableHierarchy.Metric.Query q = TestCity.HIERARCHY.customize(w).query();
        Router truth = Dijkstra.plain(g, w);
        Random r = new Random(9);
        for (int i = 0; i < 200; i++) {
            int[] s = {r.nextInt(g.nodes), r.nextInt(g.nodes)}, t = {r.nextInt(g.nodes), r.nextInt(g.nodes)}, sc = {r.nextInt(60_000), r.nextInt(60_000)}, tc = {r.nextInt(60_000), r.nextInt(60_000)};
            int best = Integer.MAX_VALUE;
            for (int a = 0; a < 2; a++) for (int b = 0; b < 2; b++) {
                SearchResult x = truth.route(s[a], t[b], false);
                if (x.found()) best = Math.min(best, sc[a] + x.millis() + tc[b]);
            }
            SearchResult got = q.route(new CustomizableHierarchy.Seeds(s, sc), new CustomizableHierarchy.Seeds(t, tc), false);
            assertThat(got.millis()).isEqualTo(best == Integer.MAX_VALUE ? -1 : best);
        }
    }

    @Test
    void alternatives_are_different_not_much_slower_and_without_loops() {
        int[] w = g.freeFlowWeights();
        CustomizableHierarchy.Metric.Query q = TestCity.HIERARCHY.customize(w).query();
        Random r = new Random(3);
        int withAlternatives = 0;
        for (int i = 0; i < 100; i++) {
            int s = r.nextInt(g.nodes), t = r.nextInt(g.nodes);
            List<SearchResult> all = q.search(CustomizableHierarchy.Seeds.at(s), CustomizableHierarchy.Seeds.at(t), false, 2);
            if (all.size() > 1) withAlternatives++;
            for (SearchResult a : all) {
                checkPath(a, s, t, w);
                assertThat(a.millis()).isBetween(all.getFirst().millis(), (int) (all.getFirst().millis() * 1.3) + 1);
                assertThat(Arrays.stream(a.edges()).map(e -> g.from[e]).distinct().count()).isEqualTo(a.edges().length);
            }
        }
        assertThat(withAlternatives).isGreaterThan(30);
    }

    @Test
    void a_trip_to_where_one_already_is_takes_no_time() {
        int[] w = g.freeFlowWeights();
        for (Router r : List.of(Dijkstra.plain(g, w), Dijkstra.aStar(g, w), new BidirectionalDijkstra(g, w), ContractionHierarchy.build(g, w).router(), TestCity.HIERARCHY.customize(w).query())) {
            assertThat(r.route(42, 42, false).millis()).isZero();
            assertThat(r.route(42, 42, false).edges()).isEmpty();
        }
    }

    @Test
    void many_threads_may_ask_while_traffic_is_replaced() throws Exception {
        int[][] w = {g.freeFlowWeights(), randomWeights(21), randomWeights(22)};
        int[][] trips = new int[60][];
        int[][] expected = new int[w.length][trips.length];
        Random r = new Random(4);
        for (int i = 0; i < trips.length; i++) trips[i] = new int[] {r.nextInt(g.nodes), r.nextInt(g.nodes)};
        for (int k = 0; k < w.length; k++) for (int i = 0; i < trips.length; i++) expected[k][i] = Dijkstra.plain(g, w[k]).route(trips[i][0], trips[i][1], false).millis();
        CustomizableHierarchy.Metric[] now = {TestCity.HIERARCHY.customize(w[0])};
        java.util.concurrent.atomic.AtomicReference<CustomizableHierarchy.Metric> current = new java.util.concurrent.atomic.AtomicReference<>(now[0]);
        try (var pool = Executors.newFixedThreadPool(5)) {
            List<Callable<Void>> work = new ArrayList<>();
            for (int t = 0; t < 4; t++) work.add(() -> {
                for (int round = 0; round < 100; round++) {
                    CustomizableHierarchy.Metric m = current.get();
                    int k = Arrays.asList(w).indexOf(m.weights), i = round % trips.length;
                    assertThat(m.query().route(trips[i][0], trips[i][1], false).millis()).isEqualTo(expected[k][i]);
                }
                return null;
            });
            work.add(() -> { for (int i = 1; i < 30; i++) current.set(TestCity.HIERARCHY.customize(w[i % 3])); return null; });
            for (var f : pool.invokeAll(work)) f.get();
        }
    }

    @Test
    void the_order_puts_the_cut_on_top_and_gives_eight_regions() {
        NestedDissection d = TestCity.HIERARCHY.dissection;
        assertThat(Arrays.stream(d.order).distinct().count()).isEqualTo(g.nodes);
        assertThat(d.topSeparator).isLessThan((int) (1.5 * Math.sqrt(g.nodes)));
        int[] size = new int[NestedDissection.REGIONS];
        for (byte b : d.region) size[b]++;
        assertThat(Arrays.stream(size).min().orElse(0)).isGreaterThan(g.nodes / 30);
        assertThat(TestCity.HIERARCHY.height()).isLessThan(g.nodes / 10);
    }
}
