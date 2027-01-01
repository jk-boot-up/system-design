package com.jkbootup.exchange.core;

/**
 * Remembers the outcome of the last N client order ids, so that an order sent again after a lost answer is recognised and not traded twice. It is part of
 * the replicated state: the standby must refuse the same repeats after a failover. The window forgets by count, never by time.
 */
final class DedupWindow {
    private final LongLongMap outcomes;
    private final long[] ring;
    private long written;

    DedupWindow(int size) {
        outcomes = new LongLongMap(size);
        ring = new long[size];
    }

    static long key(int account, int clientOrderId) {
        return ((long) account << 32) | (clientOrderId & 0xFFFF_FFFFL);
    }

    /** The order id, or minus the reason if it was refused, or {@link LongLongMap#MISSING}. */
    long find(long key) {
        return outcomes.get(key);
    }

    void remember(long key, long outcome) {
        int i = (int) (written % ring.length);
        if (written >= ring.length) outcomes.remove(ring[i]);
        ring[i] = key;
        outcomes.put(key, outcome);
        written++;
    }

    int size() {
        return outcomes.size();
    }

    /** The n-th oldest key that is still remembered. */
    long keyAt(int n) {
        long first = Math.max(0, written - ring.length);
        return ring[(int) ((first + n) % ring.length)];
    }
}
