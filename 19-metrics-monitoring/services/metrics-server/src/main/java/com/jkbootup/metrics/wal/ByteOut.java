package com.jkbootup.metrics.wal;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** A growing byte buffer with the few encodings used by the log and by blocks. */
public final class ByteOut {
    private byte[] buf = new byte[256];
    private int size;

    private void room(int n) {
        if (size + n > buf.length) buf = Arrays.copyOf(buf, Math.max(size + n, buf.length * 2));
    }

    public ByteOut u8(int v) {
        room(1);
        buf[size++] = (byte) v;
        return this;
    }

    public ByteOut i32(int v) {
        room(4);
        for (int s = 24; s >= 0; s -= 8) buf[size++] = (byte) (v >>> s);
        return this;
    }

    public ByteOut i64(long v) {
        return i32((int) (v >>> 32)).i32((int) v);
    }

    /** Seven bits a byte, lowest first: numbers below 128 take one byte. For values that are never negative. */
    public ByteOut varint(long v) {
        room(10);
        while ((v & ~0x7FL) != 0) {
            buf[size++] = (byte) (v & 0x7F | 0x80);
            v >>>= 7;
        }
        buf[size++] = (byte) v;
        return this;
    }

    /** Signed numbers near zero, folded so that -1 becomes 1 and 1 becomes 2. */
    public ByteOut zigzag(long v) {
        return varint(v << 1 ^ v >> 63);
    }

    public ByteOut text(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        varint(b.length);
        return bytes(b, b.length);
    }

    public ByteOut bytes(byte[] b, int len) {
        room(len);
        System.arraycopy(b, 0, buf, size, len);
        size += len;
        return this;
    }

    public ByteOut append(ByteOut o) {
        return bytes(o.buf, o.size);
    }

    public void clear() {
        size = 0;
    }

    public int size() {
        return size;
    }

    public byte[] array() {
        return buf;
    }
}
