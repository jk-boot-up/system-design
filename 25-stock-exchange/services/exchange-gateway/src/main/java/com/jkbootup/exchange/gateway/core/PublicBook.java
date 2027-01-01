package com.jkbootup.exchange.gateway.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/** The book as everybody may see it: how much waits at each price, and nothing about whose it is. Built from LEVEL events, which carry totals, not changes. */
public final class PublicBook {
    public record Level(int price, int quantity, int orders) {}

    /** @param event the last event that is in it */
    public record View(long event, List<Level> bids, List<Level> asks, int lastPrice, boolean halted) {}

    private final TreeMap<Integer, Level> bids = new TreeMap<>(Comparator.reverseOrder()), asks = new TreeMap<>();
    private long event;
    private int lastPrice;
    private boolean halted;

    public PublicBook(int lastPrice) {
        this.lastPrice = lastPrice;
    }

    /** Setting a total twice does no harm, so a level may arrive again after a reconnect. */
    public synchronized void level(long event, boolean buy, int price, int quantity, int orders) {
        TreeMap<Integer, Level> side = buy ? bids : asks;
        if (quantity == 0) side.remove(price); else side.put(price, new Level(price, quantity, orders));
        this.event = Math.max(this.event, event);
    }

    public synchronized void traded(long event, int price) {
        lastPrice = price;
        this.event = Math.max(this.event, event);
    }

    public synchronized void halted(boolean halted) {
        this.halted = halted;
    }

    public synchronized View view(int depth) {
        return new View(event, top(bids, depth), top(asks, depth), lastPrice, halted);
    }

    private static List<Level> top(TreeMap<Integer, Level> side, int depth) {
        List<Level> out = new ArrayList<>(Math.min(depth, side.size()));
        for (Level l : side.values()) {
            if (out.size() == depth) break;
            out.add(l);
        }
        return out;
    }
}
