package com.jkbootup.metrics.wal;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** Reads what {@link ByteOut} wrote, from an array or a mapped file. */
public final class ByteIn {
    private final ByteBuffer in;

    public ByteIn(ByteBuffer in) {
        this.in = in;
    }

    public int u8() {
        return in.get() & 0xFF;
    }

    public int i32() {
        return in.getInt();
    }

    public long i64() {
        return in.getLong();
    }

    public long varint() {
        long v = 0;
        for (int shift = 0; ; shift += 7) {
            byte b = in.get();
            v |= (long) (b & 0x7F) << shift;
            if (b >= 0) return v;
        }
    }

    public int intVar() {
        return Math.toIntExact(varint());
    }

    public long zigzag() {
        long v = varint();
        return v >>> 1 ^ -(v & 1);
    }

    public String text() {
        byte[] b = new byte[intVar()];
        in.get(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    public int position() {
        return in.position();
    }

    public boolean hasMore() {
        return in.hasRemaining();
    }
}
