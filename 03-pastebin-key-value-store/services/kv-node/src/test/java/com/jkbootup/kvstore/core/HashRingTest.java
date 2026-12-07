package com.jkbootup.kvstore.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HashRingTest {
    @Test
    void keysSpreadEvenlyAcrossNodes() {
        HashRing ring = new HashRing(List.of("a", "b", "c", "d", "e"), 128);
        Map<String, Integer> load = new HashMap<>();
        for (int i = 0; i < 100_000; i++) load.merge(ring.preferenceList("key-" + i, 1).get(0), 1, Integer::sum);
        assertThat(load).hasSize(5);
        load.values().forEach(c -> assertThat(c).isBetween(15_000, 25_000));      // 20 % each, within 25 %
    }

    @Test
    void addingANodeMovesAboutOneNthOfTheKeysAndOnlyToTheNewNode() {
        HashRing ring = new HashRing(List.of("a", "b", "c", "d", "e"), 128);
        Map<String, String> before = new HashMap<>();
        for (int i = 0; i < 50_000; i++) before.put("key-" + i, ring.preferenceList("key-" + i, 1).get(0));
        ring.add("f");
        int moved = 0;
        for (var e : before.entrySet()) {
            String now = ring.preferenceList(e.getKey(), 1).get(0);
            if (!now.equals(e.getValue())) {
                moved++;
                assertThat(now).as("a moved key goes to the new node").isEqualTo("f");
            }
        }
        assertThat(moved / 50_000.0).isBetween(0.10, 0.25);                        // about 1/6
    }

    @Test
    void preferenceListHasDistinctNodesAndIsStable() {
        HashRing ring = new HashRing(List.of("a", "b", "c", "d"), 16);
        for (int i = 0; i < 1_000; i++) {
            List<String> p = ring.preferenceList("k" + i, 3);
            assertThat(p).hasSize(3).doesNotHaveDuplicates();
            assertThat(ring.preferenceList("k" + i, 3)).isEqualTo(p);
            List<String> standIns = ring.standIns("k" + i, 3, 1);
            assertThat(standIns).hasSize(1);
            assertThat(p).doesNotContain(standIns.get(0));
        }
    }

    @Test
    void asksForMoreReplicasThanNodesGetsAllNodes() {
        assertThat(new HashRing(List.of("a", "b"), 8).preferenceList("k", 5)).hasSize(2);
    }

    @Test
    void removingANodeRemovesItFromEveryPreferenceList() {
        HashRing ring = new HashRing(List.of("a", "b", "c", "d"), 16);
        ring.remove("b");
        assertThat(ring.size()).isEqualTo(3);
        for (int i = 0; i < 500; i++) assertThat(ring.preferenceList("k" + i, 3)).doesNotContain("b");
    }
}
