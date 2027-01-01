package com.jkbootup.cache.store;

import java.util.function.Consumer;

/**
 * Finds expired entries without looking at the others. A ring of slots, one per tick; an entry sits in the slot of the tick in which it
 * expires, modulo the size of the ring. A slot is visited once per round, and entries that expire in a later round just stay.
 *
 * <p>Reads check the time themselves, so an expired value is never returned even when the wheel is late. The wheel only gives memory
 * back; without it, values that nobody asks for again would stay until eviction reaches them.
 */
final class TimerWheel {
    static final long TICK_MILLIS = 256;
    static final int SLOTS = 1024;                 // one round is a little over four minutes

    private final Entry[] slots = new Entry[SLOTS];
    private long lastTick;

    TimerWheel(long now) {
        lastTick = now / TICK_MILLIS;
    }

    void schedule(Entry e) {
        cancel(e);
        if (e.expiresAt == Long.MAX_VALUE) return;
        // never into a slot that this round has already passed
        long tick = Math.max(e.expiresAt / TICK_MILLIS + 1, lastTick + 1);
        int slot = (int) (tick % SLOTS);
        e.timerSlot = slot;
        e.timerPrev = null;
        e.timerNext = slots[slot];
        if (slots[slot] != null) slots[slot].timerPrev = e;
        slots[slot] = e;
    }

    void cancel(Entry e) {
        if (e.timerSlot < 0) return;
        if (e.timerPrev == null) slots[e.timerSlot] = e.timerNext;
        else e.timerPrev.timerNext = e.timerNext;
        if (e.timerNext != null) e.timerNext.timerPrev = e.timerPrev;
        e.timerPrev = e.timerNext = null;
        e.timerSlot = -1;
    }

    void advance(long now, Consumer<Entry> expired) {
        long tick = now / TICK_MILLIS;
        long from = Math.max(lastTick + 1, tick - SLOTS + 1);      // after a long pause one full round is enough
        for (long t = from; t <= tick; t++) {
            Entry e = slots[(int) (t % SLOTS)];
            while (e != null) {
                Entry next = e.timerNext;
                if (e.expiresAt <= now) {
                    cancel(e);
                    expired.accept(e);
                }
                e = next;
            }
        }
        lastTick = Math.max(lastTick, tick);
    }
}
