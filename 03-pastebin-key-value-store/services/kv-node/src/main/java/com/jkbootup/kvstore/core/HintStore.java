package com.jkbootup.kvstore.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/** Writes this node holds on behalf of nodes that were down (hinted handoff). Bounded: a long outage cannot exhaust memory. */
public final class HintStore {
    public record Hint(String target, String key, Versioned version) {}

    private final ConcurrentLinkedQueue<Hint> hints = new ConcurrentLinkedQueue<>();
    private final AtomicInteger size = new AtomicInteger();
    private final int capacity;

    public HintStore(int capacity) {
        this.capacity = capacity;
    }

    /** @return false when full: the hint is dropped and read repair must fix that replica later */
    public boolean add(String target, String key, Versioned v) {
        if (size.incrementAndGet() > capacity) {
            size.decrementAndGet();
            return false;
        }
        hints.add(new Hint(target, key, v));
        return true;
    }

    /** Tries to hand every hint to its target; keeps the ones whose target is still down. @return number delivered */
    public int deliver(java.util.function.Function<String, Peer> peers) {
        int delivered = 0;
        List<Hint> keep = new ArrayList<>();
        Hint h;
        while ((h = hints.poll()) != null) {
            size.decrementAndGet();
            try {
                peers.apply(h.target()).put(h.key(), h.version());
                delivered++;
            } catch (PeerUnavailableException e) {
                keep.add(h);
            }
        }
        keep.forEach(x -> add(x.target(), x.key(), x.version()));
        return delivered;
    }

    public int size() {
        return size.get();
    }
}
