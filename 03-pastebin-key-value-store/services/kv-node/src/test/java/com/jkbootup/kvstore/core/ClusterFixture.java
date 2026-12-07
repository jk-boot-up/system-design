package com.jkbootup.kvstore.core;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** An in-process cluster where any node can be switched off, so failure scenarios are exact and repeatable. */
class ClusterFixture implements AutoCloseable {
    /** What the other nodes see of a node: reachable or not. */
    static final class Link implements Peer {
        final Node node;
        volatile boolean down;

        Link(Node node) { this.node = node; }

        public String id() { return node.id(); }

        public List<Versioned> get(String key) throws PeerUnavailableException {
            if (down) throw new PeerUnavailableException(id() + " is down");
            return node.get(key);
        }

        public void put(String key, Versioned v) throws PeerUnavailableException {
            if (down) throw new PeerUnavailableException(id() + " is down");
            node.put(key, v);
        }

        public void hint(String target, String key, Versioned v) throws PeerUnavailableException {
            if (down) throw new PeerUnavailableException(id() + " is down");
            node.hint(target, key, v);
        }
    }

    final AtomicLong now = new AtomicLong(1_000_000L);
    final Map<String, Link> links = new HashMap<>();
    final Map<String, Coordinator> coordinators = new HashMap<>();
    final HashRing ring;

    ClusterFixture(int nodes, Coordinator.Config config, int hintCapacity) {
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= nodes; i++) ids.add("n" + i);
        ring = new HashRing(ids, 64);
        for (String id : ids) links.put(id, new Link(new Node(id, now::get, hintCapacity)));
        Map<String, Peer> peers = new HashMap<>(links);
        for (String id : ids) coordinators.put(id, new Coordinator(id, ring, peers, config, now::get));
    }

    static Coordinator.Config config(int n, int r, int w, boolean sloppy) {
        return new Coordinator.Config(n, r, w, 2, sloppy, Duration.ofSeconds(2));
    }

    Coordinator at(String node) { return coordinators.get(node); }

    Link link(String node) { return links.get(node); }

    /** The replicas of a key, in ring order. */
    List<String> replicasOf(String key, int n) { return ring.preferenceList(key, n); }

    String outsideReplicas(String key, int n) {
        List<String> r = replicasOf(key, n);
        return links.keySet().stream().sorted().filter(x -> !r.contains(x)).findFirst().orElseThrow();
    }

    @Override
    public void close() {
        coordinators.values().forEach(Coordinator::close);
    }
}
