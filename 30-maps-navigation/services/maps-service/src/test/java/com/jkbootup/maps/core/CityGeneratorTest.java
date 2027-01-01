package com.jkbootup.maps.core;

import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.CityGenerator;
import com.jkbootup.maps.core.city.RoadClass;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.route.Dijkstra;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CityGeneratorTest {
    private final City city = TestCity.CITY;
    private final RoadGraph g = city.graph();

    @Test
    void the_same_seed_gives_the_same_city_and_another_seed_another_one() {
        City again = CityGenerator.generate(80, 7), other = CityGenerator.generate(80, 8);
        assertThat(again.edition()).isEqualTo(city.edition());
        assertThat(again.graph().to).isEqualTo(g.to);
        assertThat(again.graph().x).isEqualTo(g.x);
        assertThat(again.graph().names).isEqualTo(g.names);
        assertThat(other.edition()).isNotEqualTo(city.edition());
        assertThat(other.graph().x).isNotEqualTo(g.x);
    }

    @Test
    void every_junction_can_be_reached_from_every_other() {
        Dijkstra d = Dijkstra.plain(g, g.freeFlowWeights());
        Random r = new Random(1);
        for (int i = 0; i < 100; i++) assertThat(d.route(r.nextInt(g.nodes), r.nextInt(g.nodes), false).found()).isTrue();
    }

    @Test
    void the_arrays_of_the_graph_agree_with_each_other() {
        for (int v = 0; v < g.nodes; v++) {
            for (int e = g.head[v]; e < g.head[v + 1]; e++) assertThat(g.from[e]).isEqualTo(v);
            for (int k = g.inHead[v]; k < g.inHead[v + 1]; k++) assertThat(g.to[g.inEdge[k]]).isEqualTo(v);
        }
        for (int e = 0; e < g.edges; e++) if (g.twin[e] >= 0) assertThat(g.twin[g.twin[e]]).isEqualTo(e);
    }

    @Test
    void it_has_one_way_streets_all_road_classes_and_several_bridges() {
        assertThat(Arrays.stream(g.twin).filter(t -> t < 0).count()).isGreaterThan(100);
        Set<RoadClass> classes = new HashSet<>();
        for (int e = 0; e < g.edges; e++) classes.add(g.classOf(e));
        assertThat(classes).containsExactlyInAnyOrder(RoadClass.values());
        assertThat(city.bridges()).hasSizeGreaterThanOrEqualTo(3).allSatisfy(b -> {
            assertThat(g.nameOf(b.eastward())).isEqualTo(b.name());
            assertThat(g.x[g.to[b.eastward()]]).isGreaterThan(g.x[g.from[b.eastward()]]);
        });
    }

    @Test
    void without_the_bridges_the_city_falls_into_two_parts() {
        int[] w = g.freeFlowWeights();
        for (City.Bridge b : city.bridges()) { w[b.eastward()] = RoadGraph.CLOSED; w[b.westward()] = RoadGraph.CLOSED; }
        City.Bridge b = city.bridges().getFirst();
        assertThat(Dijkstra.plain(g, w).route(g.from[b.eastward()], g.to[b.eastward()], false).found()).isFalse();
    }

    @Test
    void small_streets_never_join_a_motorway() {
        for (int v = 0; v < g.nodes; v++) {
            boolean motorway = false, small = false;
            for (int e = g.head[v]; e < g.head[v + 1]; e++) { motorway |= g.classOf(e) == RoadClass.MOTORWAY; small |= g.classOf(e).ordinal() > 1; }
            assertThat(motorway && small).isFalse();
        }
    }

    @Test
    void a_tiny_city_is_refused() {
        assertThatThrownBy(() -> CityGenerator.generate(10, 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
