package com.jkbootup.proximity.friends.core;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Who on this node wants to hear about whom. The node subscribes to a person's channel once, for the first local listener, and leaves it with
 * the last one. The callbacks run inside the lock: "leave" and "join" for the same channel must reach Redis in the order in which they happened here.
 */
public final class SubscriptionBook<L> {
    public interface Channel {
        void join(String user);
        void leave(String user);
    }

    private final Map<String, Set<L>> listeners = new HashMap<>();
    private final Channel channel;

    public SubscriptionBook(Channel channel) { this.channel = channel; }

    public synchronized void add(String user, L listener) {
        Set<L> s = listeners.computeIfAbsent(user, u -> new HashSet<>());
        if (s.add(listener) && s.size() == 1) channel.join(user);
    }

    public synchronized void remove(String user, L listener) {
        Set<L> s = listeners.get(user);
        if (s == null || !s.remove(listener) || !s.isEmpty()) return;
        listeners.remove(user);
        channel.leave(user);
    }

    public synchronized Set<L> of(String user) { return Set.copyOf(listeners.getOrDefault(user, Set.of())); }

    public synchronized Set<String> users() { return Set.copyOf(listeners.keySet()); }

    /** Joins every channel again: after a failure we do not know which commands arrived. Joining twice is the same as once. */
    public synchronized void joinAll() { listeners.keySet().forEach(channel::join); }
}
