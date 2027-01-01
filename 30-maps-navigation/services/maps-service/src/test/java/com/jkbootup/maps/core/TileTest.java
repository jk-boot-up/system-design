package com.jkbootup.maps.core;

import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.tile.TileBuilder;
import com.jkbootup.maps.core.tile.TileCache;
import com.jkbootup.maps.core.traffic.LiveSpeeds;
import com.jkbootup.maps.core.traffic.RegionSpeeds;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TileTest {
    private final TileBuilder builder = new TileBuilder(TestCity.CITY);
    private final RoadGraph g = TestCity.CITY.graph();

    private List<Map<String, List<MvtReader.Feature>>> all(int z) {
        int[] r = builder.range(z);
        List<Map<String, List<MvtReader.Feature>>> l = new ArrayList<>();
        for (int x = r[0]; x <= r[1]; x++) for (int y = r[2]; y <= r[3]; y++) l.add(MvtReader.read(builder.base(z, x, y)));
        return l;
    }

    @Test
    void every_street_is_on_some_tile_of_the_closest_zoom() {
        Set<Object> names = new HashSet<>();
        all(16).forEach(t -> t.getOrDefault("roads", List.of()).forEach(f -> names.add(f.attributes().get("name"))));
        Set<String> expected = new HashSet<>();
        for (int e = 0; e < g.edges; e++) expected.add(g.nameOf(e));
        assertThat(names).containsAll(expected);
    }

    @Test
    void far_views_show_only_large_roads() {
        all(10).forEach(t -> t.getOrDefault("roads", List.of()).forEach(f -> assertThat((long) f.attributes().get("class")).isZero()));
        Set<Object> close = new HashSet<>();
        all(14).forEach(t -> t.getOrDefault("roads", List.of()).forEach(f -> close.add(f.attributes().get("class"))));
        assertThat(close).containsExactlyInAnyOrder(0L, 1L, 2L, 3L);
    }

    @Test
    void nothing_is_drawn_beyond_the_buffer_and_labels_appear_once() {
        List<Object> labels = new ArrayList<>();
        for (var t : all(15)) {
            t.values().forEach(l -> l.forEach(f -> f.parts().forEach(p -> p.forEach(q -> {
                assertThat(q[0]).isBetween(-80, 4176);
                assertThat(q[1]).isBetween(-80, 4176);
            }))));
            t.getOrDefault("places", List.of()).forEach(f -> labels.add(f.attributes().get("name")));
        }
        assertThat(labels).doesNotHaveDuplicates().hasSameSizeAs(TestCity.CITY.places());
    }

    @Test
    void outer_rings_turn_the_right_way() {
        for (var t : all(14)) for (var f : t.getOrDefault("areas", List.of())) for (var ring : f.parts()) {
            double area = 0;
            for (int i = 0; i < ring.size(); i++) { int[] a = ring.get(i), b = ring.get((i + 1) % ring.size()); area += (double) a[0] * b[1] - (double) b[0] * a[1]; }
            assertThat(area).isPositive();
        }
    }

    @Test
    void a_place_lands_on_the_tile_that_the_formula_names() {
        int node = TestCity.CITY.places().getFirst().node();
        double lat = g.projection.lat(g.y[node]), lon = g.projection.lon(g.x[node]);
        int z = 14, x = (int) (TileBuilder.worldX(lon) * (1 << z)), y = (int) (TileBuilder.worldY(lat) * (1 << z));
        assertThat(MvtReader.read(builder.base(z, x, y)).get("places")).anySatisfy(f -> assertThat(f.attributes().get("name")).isEqualTo(TestCity.CITY.places().getFirst().name()));
        assertThat(builder.covers(z, x, y)).isTrue();
        assertThat(builder.covers(z, x + 500, y)).isFalse();
        assertThat(builder.covers(3, 0, 0)).isFalse();
    }

    @Test
    void the_traffic_layer_has_only_measured_roads_with_their_level() {
        int e = g.head[g.nodes / 2];
        byte[] region = TestCity.HIERARCHY.dissection.region;
        LiveSpeeds live = new LiveSpeeds(g, region, List.of(new RegionSpeeds(region[g.from[e]], "x", 1_000, new int[] {e}, new byte[] {4}, new byte[] {5})));
        List<MvtReader.Feature> found = new ArrayList<>();
        int[] r = builder.range(14);
        for (int x = r[0]; x <= r[1]; x++) for (int y = r[2]; y <= r[3]; y++) found.addAll(MvtReader.read(builder.traffic(14, x, y, live, 1_000)).getOrDefault("traffic", List.of()));
        assertThat(found).isNotEmpty().allSatisfy(f -> assertThat(f.attributes().get("level")).isEqualTo(3L));
        assertThat(TileBuilder.level(60, 60)).isZero();
        assertThat(TileBuilder.level(30, 60)).isEqualTo(1);
    }

    @Test
    void many_who_ask_for_one_tile_cause_one_build() throws Exception {
        TileCache cache = new TileCache(1_000);
        AtomicInteger built = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(16)) {
            List<Callable<byte[]>> ask = new ArrayList<>();
            for (int i = 0; i < 16; i++) ask.add(() -> cache.get(7, () -> { built.incrementAndGet(); try { Thread.sleep(50); } catch (InterruptedException x) { throw new IllegalStateException(x); } return new byte[10]; }));
            for (var f : pool.invokeAll(ask)) assertThat(f.get()).hasSize(10);
        }
        assertThat(built).hasValue(1);
    }

    @Test
    void the_cache_stays_within_its_bytes_and_keeps_what_is_used() {
        TileCache cache = new TileCache(100);
        for (int i = 0; i < 10; i++) cache.get(i, () -> new byte[10]);
        cache.get(0, () -> { throw new AssertionError("should be there"); });
        cache.get(99, () -> new byte[10]);
        assertThat(cache.bytes()).isEqualTo(100);
        cache.get(0, () -> { throw new AssertionError("was used a moment ago"); });
        AtomicInteger rebuilt = new AtomicInteger();
        cache.get(1, () -> { rebuilt.incrementAndGet(); return new byte[10]; });
        assertThat(rebuilt).hasValue(1);
    }

    @Test
    void a_failed_build_is_not_remembered() {
        TileCache cache = new TileCache(100);
        assertThatThrownBy(() -> cache.get(1, () -> { throw new IllegalStateException("no"); })).isInstanceOf(IllegalStateException.class);
        assertThat(cache.get(1, () -> new byte[3])).hasSize(3);
    }
}
