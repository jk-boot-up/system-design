package com.jkbootup.metrics.chunk;

import com.jkbootup.metrics.model.Points;
import com.jkbootup.metrics.model.Stale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XorChunkTest {
    private static final long T0 = 1_767_225_600_000L;

    private static void assertRoundTrip(Points in) {
        XorChunk c = new XorChunk();
        for (int i = 0; i < in.size(); i++) c.append(in.time(i), in.value(i));
        Points out = new Points();
        XorChunk.read(c.toBytes(), c.count(), Long.MIN_VALUE, Long.MAX_VALUE, out);
        assertEquals(in, out);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
    void anySeriesComesBackBitForBit(long seed) {
        Random r = new Random(seed);
        for (int round = 0; round < 200; round++) {
            Points p = new Points();
            long t = r.nextLong(-1L << 40, 1L << 41);
            for (int i = 0, n = 1 + r.nextInt(XorChunk.MAX_SAMPLES); i < n; i++) {
                p.add(t, switch (r.nextInt(6)) {
                    case 0 -> Double.longBitsToDouble(r.nextLong());        // any bit pattern, NaNs of all kinds included
                    case 1 -> i;
                    case 2 -> 42;
                    case 3 -> r.nextGaussian();
                    case 4 -> Stale.VALUE;
                    default -> -0.0;
                });
                t += switch (r.nextInt(5)) {
                    case 0 -> 1 + r.nextLong(1L << 36);
                    case 1 -> 15_000 + r.nextInt(200) - 100;
                    case 2 -> 1 + r.nextInt(20_000_000);
                    default -> 15_000;
                };
            }
            assertRoundTrip(p);
        }
    }

    @Test
    void theEdgesOfEveryTimestampSizeSurvive() {
        for (long dod : new long[]{-64, 63, -65, 64, -8192, 8191, -8193, 8192, -(1L << 23), (1L << 23) - 1, -(1L << 23) - 1, 1L << 23}) {
            Points p = new Points();
            long delta = 1L << 24;
            p.add(T0, 1);
            p.add(T0 + delta, 1);
            p.add(T0 + 2 * delta + dod, 1);
            p.add(T0 + 3 * delta + 2 * dod, 1);
            assertRoundTrip(p);
        }
    }

    @Test
    void aSteadyValueCostsTwoBitsASample() {
        XorChunk c = new XorChunk();
        c.append(T0, 7);
        c.append(T0 + 15_000, 7);
        int before = c.bitLength();
        for (int i = 2; i < 102; i++) c.append(T0 + i * 15_000L, 7);
        assertEquals(200, c.bitLength() - before);
    }

    @Test
    void aTypicalCounterTakesFarLessThanSixteenBytes() {
        Random r = new Random(4);
        XorChunk c = new XorChunk();
        double v = 0;
        for (int i = 0; i < 120; i++) c.append(T0 + i * 15_000L, v += r.nextInt(300));
        double perSample = c.byteLength() / 120.0;
        assertTrue(perSample < 5, "bytes a sample: " + perSample);
    }

    @Test
    void readingAPartReturnsExactlyThatPart() {
        XorChunk c = new XorChunk();
        for (int i = 0; i < 100; i++) c.append(i * 10, i);
        Points p = new Points();
        XorChunk.read(c.toBytes(), c.count(), 205, 250, p);
        assertEquals("[210=21.0 220=22.0 230=23.0 240=24.0 250=25.0]", p.toString());
    }

    @Test
    void timeMustGrow() {
        XorChunk c = new XorChunk();
        c.append(10, 1);
        assertThrows(IllegalArgumentException.class, () -> c.append(10, 2));
    }
}
