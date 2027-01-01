package com.jkbootup.scheduler.core;

import java.util.function.Consumer;

/**
 * A timer queue with constant-time insert, cancel and expiry.
 *
 * <p>Think of a clock with hands: level 0 turns once in 64 ticks, level 1 once in 64 × 64 ticks, and so on. A timer waits on the level of the
 * highest base-64 digit in which its tick differs from the current tick. When the hand of that level reaches the timer's slot, that digit has become
 * equal, so the timer moves down to a finer level. A timer moves at most {@code levels - 1} times, whatever the number of other timers.
 *
 * <p>With a tick of 10 ms and four levels: 640 ms, 41 s, 44 min and 47 h. Later timers wait in an overflow list that is looked at once per turn of the
 * highest level.
 *
 * <p>Not thread-safe on purpose: one thread owns the wheel, others hand it commands. A lock around every insert would cost more than the insert.
 */
public final class HierarchicalTimingWheel<T> {
    private static final int BITS = 6, SLOTS = 1 << BITS, MASK = SLOTS - 1;

    /** A scheduled value; keep it to cancel. It is also the list node, so cancelling needs no search. */
    public static final class Timer<T> {
        private final long tick;
        private final T value;
        private Timer<T> prev, next;
        private int level, slot;

        private Timer(long tick, T value) { this.tick = tick; this.value = value; }

        public T value() { return value; }
        public boolean pending() { return next != null; }
    }

    private final long tickMillis;
    private final int levels;
    private final Timer<T>[][] slots;            // every slot is the head of a circular doubly linked list
    private final Timer<T> overflow;
    private final long[] occupied;               // one bit per slot: finding the next busy slot is one instruction, not a walk
    private final int[] sizes;
    private long current;
    private int size;

    @SuppressWarnings("unchecked")
    public HierarchicalTimingWheel(long tickMillis, int levels, long nowMillis) {
        if (tickMillis < 1 || levels < 1 || levels > 8) throw new IllegalArgumentException("tick and levels must be positive, at most 8 levels");
        this.tickMillis = tickMillis;
        this.levels = levels;
        this.current = Math.floorDiv(nowMillis, tickMillis);
        this.slots = new Timer[levels][SLOTS];
        for (Timer<T>[] level : slots) for (int i = 0; i < SLOTS; i++) level[i] = head();
        this.overflow = head();
        this.occupied = new long[levels];
        this.sizes = new int[levels + 1];
    }

    private static <T> Timer<T> head() {
        Timer<T> h = new Timer<>(0, null);
        h.prev = h.next = h;
        return h;
    }

    /** Never fires early: the deadline is rounded up to a tick. A deadline in the past fires at the next tick. */
    public Timer<T> schedule(long deadlineMillis, T value) {
        Timer<T> t = new Timer<>(Math.max(Math.ceilDiv(deadlineMillis, tickMillis), current + 1), value);
        place(t);
        size++;
        return t;
    }

    public boolean cancel(Timer<T> t) {
        if (!t.pending()) return false;
        unlink(t);
        size--;
        return true;
    }

    /** Moves time forward and hands over every timer that is due, in order of its tick. Returns how many. */
    public int advanceTo(long nowMillis, Consumer<T> due) {
        long target = Math.floorDiv(nowMillis, tickMillis);
        int fired = 0;
        while (current < target) {
            if (size == 0) { current = target; break; }
            long ahead = occupied[0] & later((int) (current & MASK));
            long tick = ahead == 0 ? (current | MASK) + 1 : (current & ~MASK) | Long.numberOfTrailingZeros(ahead);
            if (tick > target) { current = target; break; }
            current = tick;
            if ((tick & MASK) == 0) turn(tick);
            fired += expire((int) (tick & MASK), due);
        }
        return fired;
    }

    /** Bits above the current digit. Shifting by 64 would shift by 0 in Java, so the last digit is a case of its own. */
    private static long later(int digit) { return digit == MASK ? 0 : ~0L << digit + 1; }

    /** Level 0 has made a full turn: bring down the slot that each higher hand has just reached, coarsest first. */
    private void turn(long tick) {
        int top = 1;
        while (top < levels && (tick >>> BITS * top & MASK) == 0) top++;
        if (top == levels) refill(overflow);
        for (int level = Math.min(top, levels - 1); level >= 1; level--) refill(slots[level][(int) (tick >>> BITS * level & MASK)]);
    }

    /** Detach the whole list before placing its timers again: an overflow timer may go straight back to the same list. */
    private void refill(Timer<T> head) {
        Timer<T> t = head.next;
        if (t == head) return;
        head.prev = head.next = head;
        if (t.level < levels) occupied[t.level] &= ~(1L << t.slot);
        while (t != head) {
            Timer<T> next = t.next;
            sizes[t.level]--;
            place(t);
            t = next;
        }
    }

    private int expire(int slot, Consumer<T> due) {
        Timer<T> head = slots[0][slot];
        int n = 0;
        while (head.next != head) {
            Timer<T> t = head.next;
            unlink(t);
            size--;
            n++;
            due.accept(t.value);
        }
        return n;
    }

    private void place(Timer<T> t) {
        long differs = t.tick ^ current;
        int level = differs == 0 ? 0 : (63 - Long.numberOfLeadingZeros(differs)) / BITS;
        Timer<T> head;
        if (level >= levels) {
            t.level = levels;
            head = overflow;
        } else {
            t.level = level;
            t.slot = (int) (t.tick >>> BITS * level & MASK);
            occupied[level] |= 1L << t.slot;
            head = slots[level][t.slot];
        }
        sizes[t.level]++;
        t.prev = head.prev;
        t.next = head;
        head.prev.next = t;
        head.prev = t;
    }

    private void unlink(Timer<T> t) {
        t.prev.next = t.next;
        t.next.prev = t.prev;
        t.prev = t.next = null;
        sizes[t.level]--;
        if (t.level < levels) {
            Timer<T> head = slots[t.level][t.slot];
            if (head.next == head) occupied[t.level] &= ~(1L << t.slot);
        }
    }

    public int size() { return size; }

    /** Timers per level; the last entry is the overflow list. */
    public int[] levelSizes() { return sizes.clone(); }

    /** Busy slots per level as a bit mask, for the dashboard. */
    public long[] occupiedSlots() { return occupied.clone(); }

    /** Where the hand of each level points. */
    public int[] hands() {
        int[] h = new int[levels];
        for (int i = 0; i < levels; i++) h[i] = (int) (current >>> BITS * i & MASK);
        return h;
    }
}
