package com.jkbootup.kvstore.core;

import java.util.List;

/** A replica as seen from a coordinator: this node itself, or another node over the network. */
public interface Peer {
    String id();

    /** All versions this replica holds for the key (expired ones excluded). */
    List<Versioned> get(String key) throws PeerUnavailableException;

    void put(String key, Versioned version) throws PeerUnavailableException;

    /** Asks this node to hold a write meant for {@code target}, which was unreachable, and hand it over later. */
    void hint(String target, String key, Versioned version) throws PeerUnavailableException;
}
