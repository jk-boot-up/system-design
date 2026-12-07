package com.jkbootup.kvstore.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Consistent hashing with virtual nodes. Each node owns many points on a 64-bit ring; a key belongs to the first point clockwise.
 * Adding or removing a node moves only about 1/N of the keys, and many virtual points per node smooth out the load.
 */
public final class HashRing {
    private final TreeMap<Long, String> ring = new TreeMap<>();
    private final int virtualNodes;

    public HashRing(Collection<String> nodes, int virtualNodes) {
        if (virtualNodes < 1) throw new IllegalArgumentException("virtualNodes must be positive");
        this.virtualNodes = virtualNodes;
        nodes.forEach(this::add);
    }

    public void add(String node) {
        for (int i = 0; i < virtualNodes; i++) ring.put(hash(node + "#" + i), node);
    }

    public void remove(String node) {
        ring.values().removeIf(node::equals);
    }

    public int size() {
        return (int) ring.values().stream().distinct().count();
    }

    /** The first {@code n} DISTINCT nodes clockwise from the key: where its replicas live. */
    public List<String> preferenceList(String key, int n) {
        return walk(key, n);
    }

    /** Distinct nodes clockwise from the key after the preference list: stand-ins for nodes that are down. */
    public List<String> standIns(String key, int n, int count) {
        List<String> all = walk(key, n + count);
        return new ArrayList<>(all.subList(Math.min(n, all.size()), all.size()));
    }

    private List<String> walk(String key, int count) {
        Set<String> found = new LinkedHashSet<>();
        if (ring.isEmpty()) return List.of();
        long h = hash(key);
        for (Map.Entry<Long, String> e : ring.tailMap(h, true).entrySet()) {
            found.add(e.getValue());
            if (found.size() == count) return new ArrayList<>(found);
        }
        for (Map.Entry<Long, String> e : ring.entrySet()) {          // wrap around
            found.add(e.getValue());
            if (found.size() == count) break;
        }
        return new ArrayList<>(found);
    }

    static long hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            long h = 0;
            for (int i = 0; i < 8; i++) h = (h << 8) | (d[i] & 0xff);
            return h;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
