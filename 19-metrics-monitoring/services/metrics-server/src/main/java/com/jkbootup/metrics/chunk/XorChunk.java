package com.jkbootup.metrics.chunk;

import com.jkbootup.metrics.model.Points;

/**
 * Compressed samples of one series, in the style of Facebook's Gorilla store, tuned for millisecond timestamps.
 *
 * <p>Timestamps: a scrape happens every N seconds, so the distance between samples (delta) hardly changes and the change of the
 * distance (delta of delta) is nearly always zero, which costs one bit. The other sizes cover a few milliseconds of jitter, a
 * late scrape, and a missed scrape.
 *
 * <pre>
 *   0                      the same distance as before          1 bit
 *   10   +  7 bits         -64 .. 63 ms                         9 bits
 *   110  + 14 bits         about 8 seconds either way          17 bits
 *   1110 + 24 bits         about 2 hours either way            28 bits
 *   1111 + 64 bits         anything                            68 bits
 * </pre>
 *
 * <p>Values: the bits are XORed with the previous value. Equal values give zero, one bit. Similar values share sign, exponent and
 * the top of the mantissa, so only a window in the middle differs:
 *
 * <pre>
 *   0                                  the same value
 *   10 + window                        the differing bits fit in the window of the previous sample
 *   11 + 5 bits + 6 bits + window      a new window: number of leading zeros, length, bits
 * </pre>
 *
 * A chunk is append-only and not thread-safe; {@code MemSeries} guards the open one.
 */
public final class XorChunk {
    /** 120 samples: half an hour at one scrape every 15 s. Longer chunks compress little better but every read decodes all of it. */
    public static final int MAX_SAMPLES = 120;

    private final BitOutput out = new BitOutput(64);
    private int count;
    private long minTime, lastTime, lastDelta;
    private long lastBits;
    private int leading = -1, length;

    public void append(long t, double v) {
        long bits = Double.doubleToRawLongBits(v);
        if (count == 0) {
            out.write(t, 64);
            out.write(bits, 64);
            minTime = t;
        } else {
            if (t <= lastTime) throw new IllegalArgumentException("time must grow: " + t + " after " + lastTime);
            long delta = t - lastTime;
            writeTime(delta - lastDelta);
            writeValue(bits ^ lastBits);
            lastDelta = delta;
        }
        lastTime = t;
        lastBits = bits;
        count++;
    }

    private void writeTime(long dod) {
        if (dod == 0) out.write(0, 1);
        else if (fits(dod, 7)) {
            out.write(0b10, 2);
            out.write(dod, 7);
        } else if (fits(dod, 14)) {
            out.write(0b110, 3);
            out.write(dod, 14);
        } else if (fits(dod, 24)) {
            out.write(0b1110, 4);
            out.write(dod, 24);
        } else {
            out.write(0b1111, 4);
            out.write(dod, 64);
        }
    }

    private static boolean fits(long v, int bits) {
        return v >= -(1L << (bits - 1)) && v < 1L << (bits - 1);
    }

    private void writeValue(long xor) {
        if (xor == 0) {
            out.write(0, 1);
            return;
        }
        int lead = Math.min(31, Long.numberOfLeadingZeros(xor));     // 5 bits hold 0..31; more zeros are simply written out
        int trail = Long.numberOfTrailingZeros(xor);
        int len = 64 - lead - trail;
        boolean fitsOld = leading >= 0 && lead >= leading && trail >= 64 - leading - length;
        // Reusing a wide window for a narrow difference wastes bits on every sample; a new window costs 11 bits once.
        if (fitsOld && length <= len + 11) {
            out.write(0b10, 2);
            out.write(xor >>> (64 - leading - length), length);
        } else {
            out.write(0b11, 2);
            out.write(lead, 5);
            out.write(len & 63, 6);                                  // a length of 64 is written as 0, which cannot occur otherwise
            out.write(xor >>> trail, len);
            leading = lead;
            length = len;
        }
    }

    public int count() {
        return count;
    }

    public long minTime() {
        return minTime;
    }

    public long maxTime() {
        return lastTime;
    }

    public double lastValue() {
        return Double.longBitsToDouble(lastBits);
    }

    public int byteLength() {
        return out.byteLength();
    }

    public int bitLength() {
        return out.bitLength();
    }

    public byte[] toBytes() {
        return out.toBytes();
    }

    /** Adds the samples with {@code from <= time <= to} to {@code into}. */
    public static void read(byte[] data, int count, long from, long to, Points into) {
        if (count == 0) return;
        BitInput in = new BitInput(data);
        long t = in.read(64), bits = in.read(64), delta = 0;
        int lead = 0, len = 0;
        for (int i = 0; ; ) {
            if (t > to) return;
            if (t >= from) into.add(t, Double.longBitsToDouble(bits));
            if (++i == count) return;
            delta += readTime(in);
            t += delta;
            if (in.bit()) {
                if (in.bit()) {
                    lead = (int) in.read(5);
                    len = (int) in.read(6);
                    if (len == 0) len = 64;
                }
                bits ^= in.read(len) << (64 - lead - len);
            }
        }
    }

    private static long readTime(BitInput in) {
        if (!in.bit()) return 0;
        int size = !in.bit() ? 7 : !in.bit() ? 14 : !in.bit() ? 24 : 64;
        return in.read(size) << (64 - size) >> (64 - size);          // back to a signed number
    }
}
