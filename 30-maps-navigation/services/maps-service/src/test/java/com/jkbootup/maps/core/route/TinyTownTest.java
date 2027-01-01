package com.jkbootup.maps.core.route;

import com.jkbootup.maps.core.city.Projection;
import com.jkbootup.maps.core.city.RoadGraph;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A town small enough to follow with a finger, the one that the walkthrough shows:
 * Mill, Market and West Bank on one side of a river, East Bank, Station and Park on the other, and one bridge.
 */
class TinyTownTest {
    private static final int MILL = 0, MARKET = 1, WEST = 2, EAST = 3, STATION = 4, PARK = 5;
    private static final String[] NAMES = {"Mill", "Market", "West Bank", "East Bank", "Station", "Park"};
    private static final int[][] STREETS = {{MILL, MARKET, 60}, {MARKET, WEST, 60}, {MILL, WEST, 150}, {WEST, EAST, 40}, {EAST, STATION, 50}, {STATION, PARK, 50}, {EAST, PARK, 130}};

    private final RoadGraph g = town();
    private final CustomizableHierarchy h = CustomizableHierarchy.build(g);

    private static RoadGraph town() {
        int n = STREETS.length;
        int[] from = new int[2 * n], to = new int[2 * n];
        for (int i = 0; i < n; i++) { from[2 * i] = to[2 * i + 1] = STREETS[i][0]; to[2 * i] = from[2 * i + 1] = STREETS[i][1]; }
        return new RoadGraph(new float[] {0, 1_000, 2_000, 2_600, 3_600, 4_600}, new float[] {0, 400, 0, 0, 400, 0}, from, to, new byte[2 * n], new int[2 * n], new String[] {"Street"}, new Projection(12, -38));
    }

    private int[] weights(int marketToWestSeconds) {
        int[] w = new int[g.edges];
        for (int[] s : STREETS) {
            w[g.find(s[0], s[1])] = s[2] * 1_000;
            w[g.find(s[1], s[0])] = s[2] * 1_000;
        }
        w[g.find(MARKET, WEST)] = marketToWestSeconds * 1_000;
        return w;
    }

    private static CustomizableHierarchy.Metric.Arc arc(CustomizableHierarchy.Metric m, int a, int b) {
        return m.arcs().stream().filter(x -> x.low() == a && x.high() == b || x.low() == b && x.high() == a).findFirst().orElseThrow();
    }

    private static int seconds(CustomizableHierarchy.Metric.Arc a, int from) { return (a.low() == from ? a.upward() : a.downward()) / 1_000; }

    @Test
    void the_banks_of_the_river_end_up_above_what_lies_behind_them() {
        List<Integer> order = Arrays.stream(h.dissection.order).boxed().toList();
        System.out.println("order: " + order.stream().map(v -> NAMES[v]).toList());
        h.customize(weights(60)).arcs().forEach(a -> System.out.println("  " + NAMES[a.low()] + " - " + NAMES[a.high()] + " up " + a.upward() / 1000 + " down " + a.downward() / 1000 + " via " + (a.middle() < 0 ? "road" : NAMES[a.middle()])));
        assertThat(order.indexOf(MARKET)).isLessThan(order.indexOf(WEST));
        assertThat(order.indexOf(STATION)).isLessThan(order.indexOf(EAST));
    }

    @Test
    void a_jam_changes_numbers_and_not_the_shape() {
        CustomizableHierarchy.Metric free = h.customize(weights(60)), jam = h.customize(weights(200));
        for (var m : List.of(free, jam)) System.out.println("Mill to West Bank " + seconds(arc(m, MILL, WEST), MILL) + ", back " + seconds(arc(m, MILL, WEST), WEST)
                + ", Mill to Park " + m.query().route(MILL, PARK, false).millis() / 1000 + ", settled " + m.query().route(MILL, PARK, false).settled());
        assertThat(free.arcs()).hasSameSizeAs(jam.arcs());
        assertThat(free.query().route(MILL, PARK, false).millis()).isEqualTo(260_000);
        assertThat(jam.query().route(MILL, PARK, false).millis()).isEqualTo(290_000);
        assertThat(jam.query().route(PARK, MILL, false).millis()).as("the other direction has no jam").isEqualTo(260_000);
        assertThat(seconds(arc(free, MILL, WEST), MILL)).isEqualTo(120);
        assertThat(seconds(arc(jam, MILL, WEST), MILL)).isEqualTo(150);
        assertThat(seconds(arc(jam, MILL, WEST), WEST)).isEqualTo(120);
    }
}
