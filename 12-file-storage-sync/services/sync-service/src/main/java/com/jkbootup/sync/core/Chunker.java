package com.jkbootup.sync.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Content-defined chunking (a gear-hash variant of FastCDC). A boundary is declared where a rolling hash of the last few dozen bytes
 * matches a pattern, so boundaries depend on the CONTENT, not on the position: insert a byte at the start of a file and every boundary
 * after the edit lands on the same bytes as before, so every chunk after the edit is unchanged and is not uploaded again. With fixed-size
 * chunks the same insertion shifts every later chunk.
 * <p>
 * Normalised chunking: before the average size a stricter mask is used (fewer cuts), after it a looser one, which keeps sizes close to the
 * average. Chunk sizes are always within [min, max]. Clients and servers must use the same parameters for chunks to be shared.
 */
public final class Chunker {
    public record Span(int offset, int length) {}

    private static final long[] GEAR = new long[256];

    static {
        long x = 0x9E3779B97F4A7C15L;                      // SplitMix64: a fixed, well-mixed table, identical on every client
        for (int i = 0; i < 256; i++) {
            x += 0x9E3779B97F4A7C15L;
            long z = x;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            GEAR[i] = z ^ (z >>> 31);
        }
    }

    private final int min, avg, max;
    private final long maskStrict, maskLoose;

    public Chunker(int min, int avg, int max) {
        if (min < 1 || avg < min || max < avg || Integer.bitCount(avg) != 1) throw new IllegalArgumentException("need 1 <= min <= avg <= max, avg a power of two");
        this.min = min;
        this.avg = avg;
        this.max = max;
        int bits = Integer.numberOfTrailingZeros(avg);
        this.maskStrict = mask(bits + 2);
        this.maskLoose = mask(Math.max(1, bits - 2));
    }

    /** The default for files: about 1 MiB chunks between 256 KiB and 4 MiB. */
    public static Chunker standard() { return new Chunker(256 * 1024, 1024 * 1024, 4 * 1024 * 1024); }

    /** The mask spreads its bits over the 64-bit hash (a low-bits mask would only look at the last few bytes). */
    private static long mask(int bits) {
        long m = 0;
        for (int i = 0; i < bits; i++) m |= 1L << (63 - i * (64 / bits));
        return m;
    }

    public List<Span> split(byte[] data) { return split(data, 0, data.length); }

    public List<Span> split(byte[] data, int from, int to) {
        List<Span> out = new ArrayList<>();
        int pos = from;
        while (pos < to) {
            int len = cut(data, pos, to);
            out.add(new Span(pos, len));
            pos += len;
        }
        return out;
    }

    private int cut(byte[] d, int start, int end) {
        int n = end - start;
        if (n <= min) return n;
        int limit = Math.min(n, max), normal = Math.min(avg, limit);
        long fp = 0;
        int i = min;                                                    // nothing can be cut before min; the hash needs no warm-up beyond what it sees here
        for (int k = Math.max(0, min - 64); k < i; k++) fp = (fp << 1) + GEAR[d[start + k] & 0xff];
        for (; i < normal; i++) {
            fp = (fp << 1) + GEAR[d[start + i] & 0xff];
            if ((fp & maskStrict) == 0) return i + 1;
        }
        for (; i < limit; i++) {
            fp = (fp << 1) + GEAR[d[start + i] & 0xff];
            if ((fp & maskLoose) == 0) return i + 1;
        }
        return limit;
    }
}
