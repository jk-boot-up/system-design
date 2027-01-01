package com.jkbootup.metrics.chunk;

/** Reads back what {@link BitOutput} wrote. */
final class BitInput {
    private final byte[] buf;
    private int pos;

    BitInput(byte[] buf) {
        this.buf = buf;
    }

    long read(int n) {
        long out = 0;
        while (n > 0) {
            int free = 8 - (pos & 7);
            int take = Math.min(free, n);
            int part = (buf[pos >>> 3] >>> (free - take)) & ((1 << take) - 1);
            out = (out << take) | part;
            pos += take;
            n -= take;
        }
        return out;
    }

    boolean bit() {
        boolean b = (buf[pos >>> 3] & (0x80 >>> (pos & 7))) != 0;
        pos++;
        return b;
    }
}
