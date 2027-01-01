package com.jkbootup.search.core.index;

import java.nio.ByteBuffer;

/**
 * Stores 128 small numbers with the same number of bits each. The largest number of a block decides the width, so one large gap costs only its own
 * block. 128 numbers of {@code w} bits are exactly {@code 2w} longs: no left-over bits, and a tight loop without branches per value.
 */
final class BitPacking {
    static final int BLOCK = 128;

    private BitPacking() { }

    static int width(int[] values) {
        int or = 0;
        for (int i = 0; i < BLOCK; i++) or |= values[i];
        return 32 - Integer.numberOfLeadingZeros(or);
    }

    static void pack(int[] values, int width, ByteSink out) {
        if (width == 0) return;                                  // all zero: the width byte alone says so
        long word = 0;
        int used = 0;
        for (int i = 0; i < BLOCK; i++) {
            long v = values[i] & 0xffffffffL;
            word |= v << used;
            used += width;
            if (used >= 64) {
                out.i64(word);
                used -= 64;
                word = used == 0 ? 0 : v >>> (width - used);
            }
        }
    }

    static void unpack(ByteBuffer in, int at, int width, int[] values) {
        if (width == 0) { java.util.Arrays.fill(values, 0, BLOCK, 0); return; }
        long mask = (1L << width) - 1;
        long word = in.getLong(at);
        int used = 0;
        for (int i = 0; i < BLOCK; i++) {
            long v = word >>> used;
            used += width;
            if (used >= 64) {
                used -= 64;
                at += 8;
                if (i < BLOCK - 1 || used > 0) {
                    word = in.getLong(at);
                    if (used > 0) v |= word << (width - used);
                }
            }
            values[i] = (int) (v & mask);
        }
    }

    static int bytes(int width) { return 16 * width; }
}
