package com.jkbootup.metrics.chunk;

import java.util.Arrays;

/** Appends single bits to a growing byte array, most significant bit first. */
final class BitOutput {
    private byte[] buf;
    private int bits;

    BitOutput(int bytes) {
        buf = new byte[bytes];
    }

    /** Writes the lowest {@code n} bits of {@code value}, 0 to 64. */
    void write(long value, int n) {
        int need = (bits + n + 7) >>> 3;
        if (need > buf.length) buf = Arrays.copyOf(buf, Math.max(need, buf.length * 2));
        while (n > 0) {
            int free = 8 - (bits & 7);
            int take = Math.min(free, n);
            int part = (int) (value >>> (n - take)) & ((1 << take) - 1);
            buf[bits >>> 3] |= (byte) (part << (free - take));
            bits += take;
            n -= take;
        }
    }

    int byteLength() {
        return (bits + 7) >>> 3;
    }

    int bitLength() {
        return bits;
    }

    byte[] toBytes() {
        return Arrays.copyOf(buf, byteLength());
    }
}
