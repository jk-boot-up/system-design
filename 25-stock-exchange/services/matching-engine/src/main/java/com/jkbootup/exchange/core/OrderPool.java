package com.jkbootup.exchange.core;

import java.util.Arrays;

/**
 * All open orders of the exchange, made once at the start. An order is a slot number; its fields lie in parallel arrays, and next/prev join the orders of
 * one price into a queue. Taking an order out of the middle of a queue is two writes. No object is created or dropped while trading.
 */
final class OrderPool {
    static final int NIL = -1;
    final long[] id;
    final int[] account, clientOrderId, price, open, next, prev;
    final byte[] symbol, side;
    private int free;
    private int used;

    OrderPool(int capacity) {
        id = new long[capacity];
        account = new int[capacity];
        clientOrderId = new int[capacity];
        price = new int[capacity];
        open = new int[capacity];
        next = new int[capacity];
        prev = new int[capacity];
        symbol = new byte[capacity];
        side = new byte[capacity];
        clear();
    }

    void clear() {
        for (int i = 0; i < next.length; i++) next[i] = i + 1;
        next[next.length - 1] = NIL;
        Arrays.fill(id, 0);
        free = 0;
        used = 0;
    }

    int take() {
        int s = free;
        if (s != NIL) {
            free = next[s];
            used++;
        }
        return s;
    }

    void give(int s) {
        id[s] = 0;
        next[s] = free;
        free = s;
        used--;
    }

    boolean full() {
        return free == NIL;
    }

    int used() {
        return used;
    }
}
