package com.jkbootup.cache.ring;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.cache.cluster.ClusterMap;
import com.jkbootup.cache.cluster.NodeInfo;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class HashRingTest {
    private static final int KEYS = 20_000;

    private static List<NodeInfo> nodes(int n) {
        return RingBench.nodes(n);
    }

    @Test
    void everyProcessBuildsTheSameRingWhateverTheOrderOfTheNodes() {
        List<NodeInfo> shuffled = new ArrayList<>(nodes(7));
        Collections.shuffle(shuffled, new Random(3));
        HashRing a = new HashRing(nodes(7), 160), b = new HashRing(shuffled, 160);
        for (int i = 0; i < KEYS; i++) {
            assertThat(a.primary("k" + i)).isEqualTo(b.primary("k" + i));
            assertThat(a.replica("k" + i)).isEqualTo(b.replica("k" + i));
        }
    }

    @Test
    void whenANodeDiesEachOfItsKeysBelongsToTheNodeThatHeldTheCopy() {
        List<NodeInfo> all = nodes(5);
        HashRing before = new HashRing(all, 160);
        for (NodeInfo dead : all) {
            HashRing after = new HashRing(all.stream().filter(n -> !n.equals(dead)).toList(), 160);
            for (int i = 0; i < KEYS; i++) {
                String key = "k" + i;
                NodeInfo expected = before.primary(key).equals(dead) ? before.replica(key) : before.primary(key);
                assertThat(after.primary(key)).isEqualTo(expected);
            }
        }
    }

    @Test
    void theKeysOfADeadNodeSpreadOverAllOthers() {
        HashRing ring = new HashRing(nodes(5), 160);
        Map<String, Integer> heirs = new HashMap<>();
        for (int i = 0; i < KEYS; i++) if (ring.primary("k" + i).id().equals("cache-1")) heirs.merge(ring.replica("k" + i).id(), 1, Integer::sum);
        assertThat(heirs).hasSize(4);
    }

    @Test
    void whenANodeJoinsKeysMoveOnlyToItAndOnlyItsShare() {
        HashRing before = new HashRing(nodes(4), 160), after = new HashRing(nodes(5), 160);
        int moved = 0;
        for (int i = 0; i < KEYS; i++) {
            NodeInfo was = before.primary("k" + i), is = after.primary("k" + i);
            if (was.equals(is)) continue;
            assertThat(is.id()).isEqualTo("cache-5");
            moved++;
        }
        assertThat(moved / (double) KEYS).isBetween(0.12, 0.28);
    }

    @Test
    void ownerAndCopyAreNeverTheSameNode() {
        for (int n = 2; n <= 8; n++) {
            HashRing ring = new HashRing(nodes(n), 40);
            for (int i = 0; i < 2000; i++) assertThat(ring.primary("k" + i)).isNotEqualTo(ring.replica("k" + i));
        }
    }

    @Test
    void aClusterOfOneHasNoCopyAndAnEmptyOneHasNoOwner() {
        assertThat(new HashRing(nodes(1), 160).replica("k")).isNull();
        assertThat(ClusterMap.NONE.primary("k")).isNull();
    }

    @Test
    void theHashIsPartOfTheContractSoItsValuesAreFixed() {
        assertThat(Hashing.hash64("")).isEqualTo(Hashing.mix(0xcbf29ce484222325L));
        assertThat(Hashing.hash64("a")).isEqualTo(Hashing.mix(0xaf63dc4c8601ec8cL));       // the published FNV-1a value of "a"
        assertThat(Hashing.hash64("é")).isNotEqualTo(Hashing.hash64("e"));
    }

    @Test
    void aMapSurvivesTheTripOverTheWire() {
        ClusterMap map = new ClusterMap(41, nodes(3));
        assertThat(ClusterMap.decode(map.encode())).isEqualTo(map);
        assertThat(ClusterMap.decode(ClusterMap.NONE.encode())).isEqualTo(ClusterMap.NONE);
    }
}
