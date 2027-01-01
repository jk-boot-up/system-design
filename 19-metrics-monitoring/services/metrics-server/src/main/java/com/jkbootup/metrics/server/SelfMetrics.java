package com.jkbootup.metrics.server;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.DoubleSupplier;

/** The server's own metrics, in the same text format that it scrapes, so that it can watch itself and be watched by its twin. */
public final class SelfMetrics {
    private static final double[] LIMITS_MS = {1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000};

    private static final class Histogram {
        final LongAdder[] buckets = new LongAdder[LIMITS_MS.length + 1];
        final LongAdder sumMicros = new LongAdder();

        Histogram() {
            for (int i = 0; i < buckets.length; i++) buckets[i] = new LongAdder();
        }
    }

    private final Map<String, LongAdder> counters = new ConcurrentSkipListMap<>();
    private final Map<String, Histogram> histograms = new ConcurrentSkipListMap<>();
    private final Map<String, DoubleSupplier> gauges = new TreeMap<>();

    /** {@code series} is written as it will be shown: {@code queries_total{result="ok"}}. */
    public void count(String series) {
        counters.computeIfAbsent(series, k -> new LongAdder()).increment();
    }

    public void observeMs(String name, double ms) {
        Histogram h = histograms.computeIfAbsent(name, k -> new Histogram());
        int i = 0;
        while (i < LIMITS_MS.length && ms > LIMITS_MS[i]) i++;
        h.buckets[i].increment();
        h.sumMicros.add(Math.round(ms * 1000));
    }

    public synchronized void gauge(String series, DoubleSupplier value) {
        gauges.put(series, value);
    }

    public synchronized String text() {
        StringBuilder b = new StringBuilder();
        counters.forEach((k, v) -> b.append(k).append(' ').append(v.sum()).append('\n'));
        gauges.forEach((k, v) -> b.append(k).append(' ').append(v.getAsDouble()).append('\n'));
        histograms.forEach((name, h) -> {
            long sum = 0;
            for (int i = 0; i < h.buckets.length; i++) {
                sum += h.buckets[i].sum();
                String le = i == LIMITS_MS.length ? "+Inf" : String.valueOf(LIMITS_MS[i] / 1000);
                b.append(name).append("_bucket{le=\"").append(le).append("\"} ").append(sum).append('\n');
            }
            b.append(name).append("_sum ").append(h.sumMicros.sum() / 1e6).append('\n').append(name).append("_count ").append(sum).append('\n');
        });
        return b.toString();
    }
}
