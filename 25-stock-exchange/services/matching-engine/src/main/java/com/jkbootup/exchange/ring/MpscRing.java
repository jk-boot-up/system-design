package com.jkbootup.exchange.ring;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The door of the exchange: many threads put commands in, one thread takes them out. A writer wins a ticket with one compare-and-swap, writes its slot, and
 * then marks the slot as ready. <b>The ticket decides who came first</b>, so this counter is the point where "at the same time" becomes an order.
 */
public final class MpscRing {
    private static final VarHandle READY = MethodHandles.arrayElementVarHandle(long[].class);
    private final int recordBytes, mask;
    private final ByteBuffer slots;
    private final long[] ready;
    private final Cursor tickets = new Cursor(0), read = new Cursor(0);
    private long reader;

    public MpscRing(int recordBytes, int capacity) {
        if (Integer.bitCount(capacity) != 1) throw new IllegalArgumentException("the capacity must be a power of two");
        this.recordBytes = recordBytes;
        mask = capacity - 1;
        slots = ByteBuffer.allocateDirect(recordBytes * capacity).order(ByteOrder.LITTLE_ENDIAN);
        ready = new long[capacity];
        java.util.Arrays.fill(ready, -1);
    }

    public ByteBuffer view() {
        return slots.duplicate().order(ByteOrder.LITTLE_ENDIAN);
    }

    /** A ticket for one slot, or −1 when the ring is full. Whoever has a ticket must publish it: the reader waits for it. */
    public long claim() {
        while (true) {
            long t = tickets.get();
            if (t - read.get() > mask) return -1;
            if (tickets.advance(t, t + 1)) return t;
            Thread.onSpinWait();
        }
    }

    public int offset(long ticket) {
        return (int) (ticket & mask) * recordBytes;
    }

    public void publish(long ticket) {
        READY.setRelease(ready, (int) (ticket & mask), ticket);
    }

    /** The byte offset of the next record, or −1 when it is not there yet. For the one reading thread. */
    public int peek() {
        return (long) READY.getAcquire(ready, (int) (reader & mask)) == reader ? (int) (reader & mask) * recordBytes : -1;
    }

    public void release() {
        read.set(++reader);
    }

    public long depth() {
        return Math.max(0, tickets.get() - read.get());
    }
}
