package com.jkbootup.exchange.ring;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * A ring of fixed-size records between exactly one writing and one reading thread. No lock and no compare-and-swap: each side owns one counter
 * and only reads the other's. Each side also keeps the last value it saw of the other's counter, and looks again only when that old value is not enough, so
 * most operations touch no shared memory at all.
 */
public final class SpscRing {
    private final int recordBytes, mask;
    private final ByteBuffer slots;
    private final Cursor written = new Cursor(0), read = new Cursor(0);
    private long writer, readSeen;          // used by the writing thread only
    private long reader, writtenSeen;       // used by the reading thread only

    public SpscRing(int recordBytes, int capacity) {
        if (Integer.bitCount(capacity) != 1) throw new IllegalArgumentException("the capacity must be a power of two");
        this.recordBytes = recordBytes;
        mask = capacity - 1;
        slots = ByteBuffer.allocateDirect(recordBytes * capacity).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** Each thread needs its own view, because a view has a position. */
    public ByteBuffer view() {
        return slots.duplicate().order(ByteOrder.LITTLE_ENDIAN);
    }

    /** The byte offset of the next free slot, or −1 when the ring is full. */
    public int claim() {
        if (writer - readSeen > mask) {
            readSeen = read.get();
            if (writer - readSeen > mask) return -1;
        }
        return (int) (writer & mask) * recordBytes;
    }

    public void publish() {
        written.set(++writer);
    }

    /** How many records can be read now. */
    public int available() {
        if (writtenSeen == reader) writtenSeen = written.get();
        return (int) (writtenSeen - reader);
    }

    /** The byte offset of the record {@code ahead} places after the next one. */
    public int offset(int ahead) {
        return (int) ((reader + ahead) & mask) * recordBytes;
    }

    public void release(int count) {
        reader += count;
        read.set(reader);
    }

    /** From any thread, for metrics. */
    public long depth() {
        return Math.max(0, written.get() - read.get());
    }
}
