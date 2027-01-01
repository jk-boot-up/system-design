package com.jkbootup.proximity.geo;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class StructureTest {
    @Test
    void sortedPointsBehaveLikeATreeMapOfLists() {
        SortedPoints mine = new SortedPoints();
        TreeMap<Long, List<Point>> model = new TreeMap<>();
        Random r = new Random(1);
        long id = 0;
        List<Map.Entry<Long, Point>> live = new ArrayList<>();
        for (int i = 0; i < 60_000; i++) {
            if (r.nextInt(5) < 3 || live.isEmpty()) {
                long key = r.nextInt(4) == 0 ? 42 : r.nextLong() >> r.nextInt(50);          // many equal keys, both signs, all sizes
                Point p = Point.of(++id, 0, 0);
                mine.add(key, p);
                model.computeIfAbsent(key, k -> new ArrayList<>()).add(p);
                live.add(Map.entry(key, p));
            } else {
                int at = r.nextInt(live.size());
                var e = live.set(at, live.getLast());
                live.removeLast();
                assertThat(mine.remove(e.getKey(), e.getValue().id())).isTrue();
                assertThat(mine.remove(e.getKey(), e.getValue().id())).isFalse();
                model.get(e.getKey()).remove(e.getValue());
            }
            if (i % 2_000 == 0) {
                long a = r.nextLong() >> r.nextInt(50), b = r.nextLong() >> r.nextInt(50), from = Math.min(a, b), to = Math.max(a, b);
                List<Point> got = new ArrayList<>();
                mine.range(from, to, got::add);
                assertThat(got).containsExactlyInAnyOrderElementsOf(model.subMap(from, true, to, true).values().stream().flatMap(List::stream).toList());
            }
        }
        assertThat(mine.size()).isEqualTo(live.size());
    }

    @Test
    void theQuadtreeSplitsWhereItIsCrowdedAndStaysFlatWhereItIsNot() {
        QuadtreeIndex tree = new QuadtreeIndex(8);
        Random r = new Random(2);
        for (int i = 0; i < 4_000; i++) tree.put(Point.of(i, 48 + r.nextDouble() * 0.1, 11 + r.nextDouble() * 0.1));
        tree.put(Point.of(9_999, -40, -100));
        assertThat(tree.checkInvariants()).isBetween(14, 25);
        assertThat(tree.cells(Query.of(48.05, 11.05, 500)).size()).isGreaterThan(5);
        assertThat(tree.cells(Query.of(-40, -100, 500))).hasSize(1);
        double width = tree.cells(Query.of(-40, -100, 500)).getFirst().get(1).lng() - tree.cells(Query.of(-40, -100, 500)).getFirst().get(0).lng();
        assertThat(width).isGreaterThanOrEqualTo(90);
    }

    @Test
    void theQuadtreeGivesUpItsBranchesWhenTheCrowdLeaves() {
        QuadtreeIndex tree = new QuadtreeIndex(8);
        for (int i = 0; i < 500; i++) tree.put(Point.of(i, 48 + i * 1e-4, 11));
        assertThat(tree.checkInvariants()).isGreaterThan(8);
        for (int i = 4; i < 500; i++) tree.remove(i);
        assertThat(tree.checkInvariants()).isZero();
        assertThat(tree.size()).isEqualTo(4);
    }

    @Test
    void aPointThatComesAndGoesAtTheLimitDoesNotSplitAndMergeEachTime() {
        QuadtreeIndex tree = new QuadtreeIndex(8);
        for (int i = 0; i < 9; i++) tree.put(Point.of(i, -80 + i * 20, -170 + i * 40));
        int depth = tree.checkInvariants();
        assertThat(depth).isPositive();
        for (int i = 0; i < 20; i++) { tree.remove(8); assertThat(tree.checkInvariants()).isEqualTo(depth); tree.put(Point.of(8, 80, 150)); }
    }
}
