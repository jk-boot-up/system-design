package com.jkbootup.cache.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.cache.cluster.ClusterMap;
import com.jkbootup.cache.cluster.NodeInfo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NodePartsTest {
    private static NodeInfo node(int i, long incarnation) {
        return new NodeInfo("cache-" + i, "cache-" + i, 7000, incarnation);
    }

    private static ClusterMap map(long epoch, NodeInfo... nodes) {
        return new ClusterMap(epoch, List.of(nodes));
    }

    /** After the change every key must be on both of its new nodes, if at least one old holder is still there. */
    private static void assertEveryKeyReachesItsNewNodes(ClusterMap before, ClusterMap after) {
        for (int i = 0; i < 5000; i++) {
            String key = "k" + i;
            List<NodeInfo> holders = new ArrayList<>(), had = new ArrayList<>(List.of(before.primary(key), before.replica(key)));
            for (NodeInfo n : had) if (after.contains(n)) holders.add(n);
            assertThat(holders).isNotEmpty();
            int sends = 0;
            for (NodeInfo n : had)
                if (after.contains(n)) {
                    List<NodeInfo> to = Rebalancer.targets(before, after, n, key);
                    holders.addAll(to);
                    sends += to.size();
                }
            assertThat(holders).contains(after.primary(key), after.replica(key)).doesNotHaveDuplicates();
            assertThat(sends).isLessThanOrEqualTo(2);
        }
    }

    @Test
    void everyKeyHasTwoHoldersAgainAfterAnySingleChange() {
        ClusterMap three = map(1, node(1, 1), node(2, 1), node(3, 1)), four = map(2, node(1, 1), node(2, 1), node(3, 1), node(4, 1));
        assertEveryKeyReachesItsNewNodes(three, four);                                                  // a node joins
        assertEveryKeyReachesItsNewNodes(four, map(3, node(1, 1), node(2, 1), node(3, 1)));             // the same node dies
        assertEveryKeyReachesItsNewNodes(four, map(3, node(2, 1), node(3, 1), node(4, 1)));             // another one dies
        assertEveryKeyReachesItsNewNodes(three, map(2, node(1, 1), node(2, 9), node(3, 1)));            // one comes back empty
    }

    @Test
    void clusterMessagesSurviveTheTrip() {
        ClusterMap map = map(7, node(1, 3), node(2, 4));
        for (Membership.Message m : List.of(new Membership.Ping(node(1, 3), 123, false, map), new Membership.Pong(node(2, 4), 123, true, ClusterMap.NONE),
                new Membership.Propose(node(1, 3), 7, map), new Membership.Vote(node(2, 4), 8, true, 8)))
            assertThat(GossipCodec.decode(GossipCodec.encode(m))).isEqualTo(m);
        for (String bad : new String[]{"PING", "PING x", "HELLO cache-1@h:1#1 2", ""})
            assertThatThrownBy(() -> GossipCodec.decode(bad)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aKeyIsHotWhileManyWantItAndNotLonger() {
        int[] dice = {0};
        HotKeys hot = new HotKeys(500, () -> dice[0]++ % HotKeys.SAMPLE);
        for (int i = 0; i < 1600; i++) hot.record("star");
        for (int i = 0; i < 160; i++) hot.record("normal" + i % 10);
        assertThat(hot.isHot("star")).isFalse();             // the second is not over yet
        hot.rotate();
        assertThat(hot.current()).containsExactly(Map.entry("star", 1600L));
        hot.rotate();
        assertThat(hot.isHot("star")).isFalse();
    }

    @Test
    void aBadConfigurationStopsTheStart() {
        Map<String, String> env = new HashMap<>(Map.of("NODE_ID", "cache-1", "CACHE_PASSWORD", "a-password-long-enough",
                "CLUSTER_VOTERS", "cache-1:7000,b@cache-2.svc:7001,cache-3:7000"));
        NodeConfig c = NodeConfig.fromEnvironment(env);
        assertThat(c.voters()).extracting(Membership.Address::id).containsExactly("cache-1", "b", "cache-3");
        env.put("CLUSTER_VOTERS", "cache-1:7000,cache-2:7000");
        assertThatThrownBy(() -> NodeConfig.fromEnvironment(env)).hasMessageContaining("odd");
        env.put("CACHE_PASSWORD", "short");
        assertThatThrownBy(() -> NodeConfig.fromEnvironment(env)).hasMessageContaining("16");
        env.remove("CACHE_PASSWORD");
        assertThatThrownBy(() -> NodeConfig.fromEnvironment(env)).hasMessageContaining("not set");
    }
}
