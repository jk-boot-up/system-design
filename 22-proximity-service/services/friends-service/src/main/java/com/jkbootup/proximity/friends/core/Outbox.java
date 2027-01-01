package com.jkbootup.proximity.friends.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Messages waiting for one connection, at most one for each key. A newer message replaces the waiting one and keeps its place in the line. A
 * phone in a tunnel therefore holds at most one message for each friend in our memory, however long the tunnel is, and gets the newest state
 * when it comes out.
 */
public final class Outbox {
    private final Map<String, String> waiting = new LinkedHashMap<>();
    private boolean closed;

    /** @return whether a waiting message was replaced */
    public synchronized boolean offer(String key, String message) {
        if (closed) return false;
        boolean replaced = waiting.put(key, message) != null;
        notifyAll();
        return replaced;
    }

    /** Waits for the next message. @return null when closed */
    public synchronized String take() throws InterruptedException {
        while (waiting.isEmpty() && !closed) wait();
        if (closed) return null;
        var first = waiting.entrySet().iterator();
        String message = first.next().getValue();
        first.remove();
        return message;
    }

    public synchronized void close() {
        closed = true;
        waiting.clear();
        notifyAll();
    }

    public synchronized int size() { return waiting.size(); }
}
