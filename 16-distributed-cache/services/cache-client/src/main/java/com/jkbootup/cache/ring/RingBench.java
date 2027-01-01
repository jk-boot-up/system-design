package com.jkbootup.cache.ring;

import com.jkbootup.cache.cluster.NodeInfo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** How evenly do keys spread, and how many move when a node joins? Printed for several numbers of virtual nodes. */
public final class RingBench {
    private static final int KEYS = 200_000;

    private RingBench() {
    }

    public static void main(String[] args) {
        System.out.printf("%,d keys on 10 nodes%n%-14s %10s %10s %16s %14s%n", KEYS, "virtual nodes", "fullest", "emptiest", "moved, 10 to 11",
                "ring memory");
        for (int v : new int[]{1, 10, 40, 160, 640}) {
            HashRing ring = new HashRing(nodes(10), v), grown = new HashRing(nodes(11), v);
            Map<String, Integer> count = new HashMap<>();
            nodes(10).forEach(n -> count.put(n.id(), 0));
            int moved = 0;
            for (int i = 0; i < KEYS; i++) {
                String key = "product:v1:" + i;
                count.merge(ring.primary(key).id(), 1, Integer::sum);
                if (!ring.primary(key).id().equals(grown.primary(key).id())) moved++;
            }
            double fair = KEYS / 10.0;
            System.out.printf("%-14d %9.0f%% %9.0f%% %15.1f%% %11d kB%n", v, 100 * count.values().stream().mapToInt(i -> i).max().orElseThrow() / fair,
                    100 * count.values().stream().mapToInt(i -> i).min().orElseThrow() / fair, 100.0 * moved / KEYS, 10 * v * 16 / 1024);
        }
        int moved = 0;
        for (int i = 0; i < KEYS; i++) {
            long h = Hashing.hash64("product:v1:" + i) >>> 1;
            if (h % 10 != h % 11) moved++;
        }
        System.out.printf("for comparison, hash modulo number of nodes: %.1f%% move%n", 100.0 * moved / KEYS);
    }

    static List<NodeInfo> nodes(int n) {
        List<NodeInfo> nodes = new ArrayList<>();
        for (int i = 1; i <= n; i++) nodes.add(new NodeInfo("cache-" + i, "cache-" + i, 7000, 1));
        return nodes;
    }
}
