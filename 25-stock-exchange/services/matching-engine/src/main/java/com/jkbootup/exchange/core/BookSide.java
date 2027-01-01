package com.jkbootup.exchange.core;

import java.util.Arrays;

/** All resting buy orders, or all resting sell orders, of one instrument: a queue for each price, and quick access to the best price. */
final class BookSide {
    private final OrderPool pool;
    private final boolean buys;
    private final int[] head = new int[PriceBitmap.SIZE], tail = new int[PriceBitmap.SIZE], count = new int[PriceBitmap.SIZE];
    private final long[] total = new long[PriceBitmap.SIZE];
    private final PriceBitmap levels = new PriceBitmap();
    private int best = -1;

    BookSide(OrderPool pool, boolean buys) {
        this.pool = pool;
        this.buys = buys;
        Arrays.fill(head, OrderPool.NIL);
        Arrays.fill(tail, OrderPool.NIL);
    }

    /** The highest buy or the lowest sell price; −1 when the side is empty. */
    int best() {
        return best;
    }

    /** The next price away from the best one, or −1. */
    int after(int price) {
        return buys ? levels.atOrBelow(price - 1) : levels.atOrAbove(price + 1);
    }

    /** Would an order from the other side, limited to {@code limit}, trade at {@code price}? */
    boolean reaches(int price, int limit) {
        return price != -1 && (buys ? price >= limit : price <= limit);
    }

    int first(int price) {
        return head[price];
    }

    long total(int price) {
        return total[price];
    }

    int count(int price) {
        return count[price];
    }

    /** Puts an order behind everyone who already waits at its price. */
    void append(int s) {
        int p = pool.price[s];
        int t = tail[p];
        pool.prev[s] = t;
        pool.next[s] = OrderPool.NIL;
        if (t == OrderPool.NIL) {
            head[p] = s;
            levels.set(p);
            if (best == -1 || (buys ? p > best : p < best)) best = p;
        } else {
            pool.next[t] = s;
        }
        tail[p] = s;
        total[p] += pool.open[s];
        count[p]++;
    }

    void reduce(int s, int by) {
        pool.open[s] -= by;
        total[pool.price[s]] -= by;
    }

    void remove(int s) {
        int p = pool.price[s], before = pool.prev[s], behind = pool.next[s];
        if (before == OrderPool.NIL) head[p] = behind; else pool.next[before] = behind;
        if (behind == OrderPool.NIL) tail[p] = before; else pool.prev[behind] = before;
        total[p] -= pool.open[s];
        count[p]--;
        if (head[p] == OrderPool.NIL) {
            levels.clear(p);
            if (p == best) best = after(p);
        }
    }
}
