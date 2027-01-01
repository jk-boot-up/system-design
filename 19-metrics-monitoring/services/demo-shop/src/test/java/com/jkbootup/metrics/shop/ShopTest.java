package com.jkbootup.metrics.shop;

import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShopTest {
    private static double sum(String text, String prefix) {
        return text.lines().filter(l -> l.startsWith(prefix)).mapToDouble(l -> Double.parseDouble(l.substring(l.lastIndexOf(' ') + 1))).sum();
    }

    @Test
    void requestsAreCountedOnceInTheCounterAndOnceInTheHistogram() {
        ShopMetrics m = new ShopMetrics(new SplittableRandom(1));
        for (int i = 0; i < 100; i++) m.advance(0.1, Faults.NONE);
        String t = m.text();
        assertEquals(500, sum(t, "http_requests_total"), 1);
        assertEquals(sum(t, "http_requests_total"), sum(t, "http_request_duration_seconds_count"));
        String inf = String.join("\n", t.lines().filter(l -> l.contains("le=\"+Inf\"")).toList());
        assertEquals(sum(t, "http_requests_total"), sum(inf, "http"));
    }

    @Test
    void faultsShowInTheMetrics() {
        ShopMetrics m = new ShopMetrics(new SplittableRandom(1));
        m.advance(20, new Faults(0.5, 800, false, 30, 100));
        String errors = String.join("\n", m.text().lines().filter(l -> l.contains("code=\"500\"")).toList());
        assertEquals(1000, sum(errors, "http_requests_total"), 100);
        assertEquals(30, m.text().lines().filter(l -> l.startsWith("logins_total{")).count());
        assertThrows(IllegalArgumentException.class, () -> new Faults(2, 0, false, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new Faults(Double.NaN, 0, false, 0, 1));
    }

    @Test
    void theFleetIsAFunctionOfTime() {
        assertEquals(Fleet.text(3, 40, 5_000), Fleet.text(3, 40, 5_999));
        assertEquals(40, Fleet.text(3, 40, 5_000).lines().count());
        assertTrue(Fleet.counter(3, 1, 11) > Fleet.counter(3, 1, 10));
    }

    @Test
    void theInboxShowsARepeatedMessageOnce() {
        Inbox i = new Inbox();
        assertTrue(i.receive("k", "{}"));
        assertTrue(i.receive("k", "{}"));
        assertTrue(i.json().startsWith("{\"count\":1,\"repeats\":1"));
        i.broken(true);
        assertFalse(i.receive("x", "{}"));
    }

    @Test
    void percentilesAreTakenFromTheSortedTimes() {
        double[] v = new double[100];
        for (int k = 0; k < 100; k++) v[k] = k + 1;
        assertEquals(50, LoadTest.at(v, 0.5));
        assertEquals(99, LoadTest.at(v, 0.99));
        assertEquals(12, LoadTest.number("{\"stored\":12,\"x\":3}", "stored"));
    }
}
