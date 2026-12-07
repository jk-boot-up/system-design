package com.jkbootup.kvstore.core;

import java.util.List;
import java.util.function.LongSupplier;

/** A node's own storage seen as a {@link Peer}: what other coordinators (and this node's coordinator) talk to. */
public final class Node implements Peer {
    private final String id;
    private final LocalStore store;
    private final HintStore hints;

    public Node(String id, LongSupplier nowMs, int hintCapacity) {
        this.id = id;
        this.store = new LocalStore(nowMs);
        this.hints = new HintStore(hintCapacity);
    }

    @Override public String id() { return id; }

    @Override public List<Versioned> get(String key) { return store.get(key); }

    @Override public void put(String key, Versioned version) { store.put(key, version); }

    @Override
    public void hint(String target, String key, Versioned version) throws PeerUnavailableException {
        if (!hints.add(target, key, version)) throw new PeerUnavailableException("hint store full on " + id);
    }

    public LocalStore store() { return store; }

    public HintStore hints() { return hints; }
}
