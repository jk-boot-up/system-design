package com.jkbootup.cache.cluster;

import com.jkbootup.cache.ring.HashRing;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Who is in the cluster, as of one epoch. Everything else (who owns a key, who holds its copy) is computed from this, so nodes and
 * clients agree as soon as they hold the same map. A higher epoch always wins. Epoch 0 means "no map yet".
 */
public final class ClusterMap {
    public static final int VIRTUAL_NODES = 160;
    public static final ClusterMap NONE = new ClusterMap(0, List.of());

    private final long epoch;
    private final List<NodeInfo> nodes;
    private final HashRing ring;

    public ClusterMap(long epoch, Collection<NodeInfo> nodes) {
        this.epoch = epoch;
        this.nodes = nodes.stream().sorted().toList();
        this.ring = new HashRing(this.nodes, VIRTUAL_NODES);
    }

    public long epoch() {
        return epoch;
    }

    public List<NodeInfo> nodes() {
        return nodes;
    }

    public NodeInfo primary(String key) {
        return ring.primary(key);
    }

    /** The node that holds the copy, or null in a cluster of one. */
    public NodeInfo replica(String key) {
        return ring.replica(key);
    }

    public Optional<NodeInfo> byId(String id) {
        return nodes.stream().filter(n -> n.id().equals(id)).findFirst();
    }

    public boolean contains(NodeInfo node) {
        return nodes.contains(node);
    }

    public String encode() {
        return epoch + ";" + String.join(",", nodes.stream().map(NodeInfo::encode).toList());
    }

    public static ClusterMap decode(String s) {
        int semi = s.indexOf(';');
        if (semi < 1) throw new IllegalArgumentException("bad cluster map: " + s);
        List<NodeInfo> nodes = new ArrayList<>();
        for (String part : s.substring(semi + 1).split(",")) if (!part.isEmpty()) nodes.add(NodeInfo.decode(part));
        return new ClusterMap(Long.parseLong(s.substring(0, semi)), nodes);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ClusterMap m && m.epoch == epoch && m.nodes.equals(nodes);
    }

    @Override
    public int hashCode() {
        return Long.hashCode(epoch) * 31 + nodes.hashCode();
    }

    @Override
    public String toString() {
        return encode();
    }
}
