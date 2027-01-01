package com.jkbootup.cache.ring;

import com.jkbootup.cache.cluster.NodeInfo;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Consistent hashing with virtual nodes. Every node takes many points on a circle of 2^64 positions; a key belongs to the node at the
 * next point clockwise, and its copy lives on the next point that belongs to a <em>different</em> node.
 *
 * <p>That choice of the copy is what makes failover cheap: take a node off the ring and each of its keys now belongs to exactly the
 * node that already holds the copy. Nothing has to be moved before reads can go on.
 *
 * <p>Points depend only on the node's name, not on its address or on the order in which nodes joined, so every process that knows the
 * same names builds the same ring. Immutable, so it can be read without locks.
 */
public final class HashRing {
    private final long[] points;
    private final NodeInfo[] primaryAt;
    private final NodeInfo[] replicaAt;      // computed once per point, so finding both owners is one binary search

    public HashRing(List<NodeInfo> nodes, int virtualNodes) {
        if (virtualNodes < 1) throw new IllegalArgumentException("at least one virtual node");
        record Point(long at, NodeInfo node) {
        }
        Point[] all = new Point[nodes.size() * virtualNodes];
        int n = 0;
        for (NodeInfo node : nodes)
            for (int v = 0; v < virtualNodes; v++) all[n++] = new Point(Hashing.hash64(node.id() + "#" + v), node);
        // the name breaks a tie between equal points, so two processes can never order them differently
        Arrays.sort(all, Comparator.comparingLong(Point::at).thenComparing(Point::node));
        points = new long[n];
        primaryAt = new NodeInfo[n];
        replicaAt = new NodeInfo[n];
        for (int i = 0; i < n; i++) {
            points[i] = all[i].at();
            primaryAt[i] = all[i].node();
        }
        for (int i = 0; i < n; i++)
            for (int step = 1; step < n; step++) {
                NodeInfo next = primaryAt[(i + step) % n];
                if (!next.id().equals(primaryAt[i].id())) {
                    replicaAt[i] = next;
                    break;
                }
            }
    }

    public NodeInfo primary(String key) {
        return points.length == 0 ? null : primaryAt[index(key)];
    }

    public NodeInfo replica(String key) {
        return points.length == 0 ? null : replicaAt[index(key)];
    }

    private int index(String key) {
        int i = Arrays.binarySearch(points, Hashing.hash64(key));
        if (i < 0) i = -i - 1;
        return i == points.length ? 0 : i;      // past the last point: the circle closes
    }
}
