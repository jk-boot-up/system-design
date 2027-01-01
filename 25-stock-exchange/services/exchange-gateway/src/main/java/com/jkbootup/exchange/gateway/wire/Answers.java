package com.jkbootup.exchange.gateway.wire;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds the waiting request an event belongs to. The gateway sends commands on one connection and hears the outcome on another, the feed, which has the outcomes of all
 * gateways in one order without gaps. So an answer cannot be lost: after a break the feed goes on where it stopped.
 */
public final class Answers {
    /** Everything the engine said about one command. */
    public record Outcome(List<Wire.Event> events) {
        public Wire.Event first() { return events.getFirst(); }
        public long lastSeq() { return events.getLast().seq(); }
    }

    private record Waiting(Wire.Command command, CompletableFuture<Outcome> future) {}

    private final ConcurrentHashMap<String, Waiting> waiting = new ConcurrentHashMap<>();
    private final List<Wire.Event> current = new ArrayList<>();         // feed thread only

    static String key(Wire.Command c) {
        return switch (c.type()) {
            case Wire.CANCEL -> "cancel:" + c.account() + ":" + c.orderId();
            case Wire.HALT, Wire.RESUME -> "market:" + c.symbol();
            default -> "client:" + c.account() + ":" + c.clientOrderId();
        };
    }

    static String key(Wire.Event first) {
        return switch (first.type()) {
            case Wire.CANCELED -> "cancel:" + first.account() + ":" + first.orderId();
            case Wire.HALTED, Wire.RESUMED -> "market:" + first.symbol();
            case Wire.REJECTED -> first.clientOrderId() != 0 ? "client:" + first.account() + ":" + first.clientOrderId() : "cancel:" + first.account() + ":" + first.orderId();
            default -> "client:" + first.account() + ":" + first.clientOrderId();
        };
    }

    /** @return null when the same request is already under way */
    public CompletableFuture<Outcome> expect(Wire.Command c) {
        CompletableFuture<Outcome> f = new CompletableFuture<>();
        return waiting.putIfAbsent(key(c), new Waiting(c, f)) == null ? f : null;
    }

    public void forget(Wire.Command c) {
        waiting.remove(key(c));
    }

    /** What must be sent again to a new leader. Repeating is safe: the engine knows the client order ids it has seen. */
    public Collection<Wire.Command> unanswered() {
        return waiting.values().stream().map(Waiting::command).toList();
    }

    public int size() {
        return waiting.size();
    }

    public void on(Wire.Event e) {
        if (!current.isEmpty() && current.getFirst().command() != e.command()) current.clear();      // the feed began in the middle of a command
        current.add(e);
        if (!e.last()) return;
        Waiting w = waiting.remove(key(current.getFirst()));
        if (w != null) w.future().complete(new Outcome(List.copyOf(current)));
        current.clear();
    }
}
