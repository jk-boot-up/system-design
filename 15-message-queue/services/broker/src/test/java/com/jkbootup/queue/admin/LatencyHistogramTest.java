package com.jkbootup.queue.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

class LatencyHistogramTest {

    @Test
    void percentilesAreAtMostAFewPercentTooHighAndNeverTooLow() {
        var random = new Random(9);
        var h = new LatencyHistogram();
        long[] values = random.longs(100_000, 0, 24).map(e -> (1L << e) + random.nextLong(1L << e)).toArray();
        for (long v : values) h.record(v);
        Arrays.sort(values);
        for (double q : new double[]{0.01, 0.5, 0.95, 0.99, 0.999, 1}) {
            long exact = values[(int) Math.ceil(q * values.length) - 1], told = h.quantileNanos(q);
            assertTrue(told >= exact && told <= exact * 1.04 + 1, q + ": " + told + " for " + exact);
        }
        assertEquals(100_000, h.count());
        assertEquals(0, new LatencyHistogram().quantileNanos(0.5));
    }
}
