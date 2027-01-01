package com.jkbootup.objects.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.objects.core.Placement.Node;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class PlacementTest {
    private static final List<Node> SEVEN = List.of(new Node(1, "a", 1), new Node(2, "a", 1), new Node(3, "a", 1), new Node(4, "b", 1), new Node(5, "b", 1), new Node(6, "c", 1), new Node(7, "c", 1));

    private static UUID blob(Random r) { return new UUID(r.nextLong(), r.nextLong()); }
    private static Set<Integer> ids(List<Node> n) { return n.stream().map(Node::id).collect(Collectors.toSet()); }

    @Test
    void aStripeLiesOnDifferentNodesAndNoZoneHoldsMoreThanTheCodeCanLose() {
        Random r = new Random(1);
        for (int i = 0; i < 2000; i++) {
            var c = Placement.choose(blob(r), i, SEVEN, 6, 2);
            assertThat(ids(c.nodes())).hasSize(6);
            assertThat(c.spread()).isTrue();
            c.nodes().stream().collect(Collectors.groupingBy(Node::zone, Collectors.counting())).values().forEach(n -> assertThat(n).isLessThanOrEqualTo(2));
        }
    }

    @Test
    void copiesGoToThreeZones() {
        Random r = new Random(2);
        for (int i = 0; i < 500; i++) assertThat(Placement.choose(blob(r), 0, SEVEN, 3, 1).nodes().stream().map(Node::zone).distinct()).hasSize(3);
    }

    @Test
    void withTooFewZonesTheRuleGivesWayAndSaysSo() {
        var c = Placement.choose(new UUID(1, 2), 0, SEVEN.subList(0, 5), 5, 2);
        assertThat(c.nodes()).hasSize(5);
        assertThat(c.spread()).isFalse();
    }

    @Test
    void theOrderOfTheNodeListDoesNotMatter() {
        var reversed = new ArrayList<>(SEVEN).reversed();
        for (int i = 0; i < 100; i++) assertThat(Placement.choose(new UUID(3, i), i, reversed, 6, 2)).isEqualTo(Placement.choose(new UUID(3, i), i, SEVEN, 6, 2));
    }

    @Test
    void aNewNodeTakesItsShareAndMovesNothingElse() {
        List<Node> ten = new ArrayList<>(), eleven;
        for (int i = 1; i <= 10; i++) ten.add(new Node(i, "z" + i, 1));
        eleven = new ArrayList<>(ten);
        eleven.add(new Node(11, "z11", 1));
        Random r = new Random(4);
        int moved = 0, stripes = 5000;
        for (int i = 0; i < stripes; i++) {
            UUID b = blob(r);
            var before = ids(Placement.choose(b, 0, ten, 6, 2).nodes());
            var after = ids(Placement.choose(b, 0, eleven, 6, 2).nodes());
            var fresh = new HashSet<>(after);
            fresh.removeAll(before);
            assertThat(fresh).isSubsetOf(11);                  // never from one old node to another old node
            moved += fresh.size();
        }
        assertThat(moved / (double) stripes).isBetween(0.50, 0.59);     // 6 shards on 11 nodes: 6/11 = 0.545
    }

    @Test
    void doubleWeightDrawsDoubleTheShards() {
        List<Node> nodes = List.of(new Node(1, "a", 1), new Node(2, "b", 2), new Node(3, "c", 1));
        Random r = new Random(5);
        int[] n = new int[4];
        for (int i = 0; i < 20_000; i++) n[Placement.choose(blob(r), 0, nodes, 1, 1).nodes().getFirst().id()]++;
        assertThat(n[2] / 20_000.0).isBetween(0.48, 0.52);
    }

    @Test
    void aRepairAvoidsTheNodesOfTheStripeAndFullZones() {
        for (int i = 0; i < 200; i++) {
            var c = Placement.choose(new UUID(6, i), 0, SEVEN, 1, 2, Set.of(1, 4, 5, 6), List.of("a", "b", "b", "c"));
            assertThat(c.nodes().getFirst().id()).isIn(2, 3, 7);
        }
    }
}
