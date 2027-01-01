package com.jkbootup.search.core.index;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** A growing byte array with the few encodings a segment needs. */
final class ByteSink {
    private byte[] data;
    private int size;

    ByteSink(int capacity) { data = new byte[Math.max(16, capacity)]; }

    int size() { return size; }

    private void room(int n) { if (size + n > data.length) data = Arrays.copyOf(data, Math.max(size + n, data.length * 2)); }

    void u8(int v) { room(1); data[size++] = (byte) v; }

    void i32(int v) { room(4); for (int s = 24; s >= 0; s -= 8) data[size++] = (byte) (v >>> s); }

    void i64(long v) { room(8); for (int s = 56; s >= 0; s -= 8) data[size++] = (byte) (v >>> s); }

    /** Seven bits per byte; the top bit says "more follows". Small numbers, which gaps and positions mostly are, take one byte. */
    void varint(int v) {
        room(5);
        while ((v & ~0x7f) != 0) { data[size++] = (byte) (v & 0x7f | 0x80); v >>>= 7; }
        data[size++] = (byte) v;
    }

    void bytes(byte[] b, int off, int len) { room(len); System.arraycopy(b, off, data, size, len); size += len; }

    void text(String s) { byte[] b = s.getBytes(StandardCharsets.UTF_8); varint(b.length); bytes(b, 0, b.length); }

    void append(ByteSink other) { bytes(other.data, 0, other.size); }

    void setI32(int at, int v) { for (int s = 24; s >= 0; s -= 8) data[at++] = (byte) (v >>> s); }

    ByteBuffer toBuffer() { return ByteBuffer.wrap(Arrays.copyOf(data, size)); }

    byte[] array() { return data; }
}
