package com.jkbootup.queue.record;

import java.nio.ByteBuffer;

/** Variable-length integers with zig-zag, so small numbers of either sign take one byte. Lengths and deltas are nearly always small. */
final class Varint {

    private Varint() {}

    static void put(ByteBuffer out, long value) {
        long v = (value << 1) ^ (value >> 63);
        while ((v & ~0x7FL) != 0) {
            out.put((byte) (v & 0x7F | 0x80));
            v >>>= 7;
        }
        out.put((byte) v);
    }

    static long get(ByteBuffer in) {
        long v = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            byte b = in.get();
            v |= (long) (b & 0x7F) << shift;
            if (b >= 0) return (v >>> 1) ^ -(v & 1);
        }
        throw new CorruptBatchException("a varint is longer than ten bytes");
    }

    static int size(long value) {
        long v = (value << 1) ^ (value >> 63);
        return v == 0 ? 1 : (70 - Long.numberOfLeadingZeros(v)) / 7;
    }
}
