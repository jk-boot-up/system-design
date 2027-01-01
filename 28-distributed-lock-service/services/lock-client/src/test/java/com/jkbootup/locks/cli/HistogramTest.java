package com.jkbootup.locks.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HistogramTest {
    @Test
    void percentilesAreExact() {
        Histogram h = new Histogram();
        for (int i = 2_000; i >= 1; i--) h.add(i * 1_000_000L);
        assertEquals(1_000, h.percentile(50));
        assertEquals(1_980, h.percentile(99));
        assertEquals(2_000, h.max());
        assertTrue(Double.isNaN(new Histogram().percentile(50)));
    }
}
