package com.jkbootup.locks.node;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.DoubleSupplier;

/** Counters, gauges and histograms in the Prometheus text format. */
public final class Metrics {
    private static final double[] BOUNDS = {0.0005, 0.001, 0.002, 0.005, 0.01, 0.02, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10};

    private static final class Histogram {
        final AtomicLongArray buckets = new AtomicLongArray(BOUNDS.length + 1);
        final LongAdder nanos = new LongAdder();

        void record(long n) {
            double s = n / 1e9;
            int i = 0;
            while (i < BOUNDS.length && s > BOUNDS[i]) i++;
            buckets.incrementAndGet(i);
            nanos.add(n);
        }
    }

    private final Map<String, LongAdder> counters = new ConcurrentHashMap<>();
    private final Map<String, Histogram> histograms = new ConcurrentHashMap<>();
    private final Map<String, DoubleSupplier> gauges = new ConcurrentHashMap<>();

    /** {@code name} may carry labels: {@code locks_requests_total{operation="acquire",result="granted"}}. */
    public void count(String name) {
        counters.computeIfAbsent(name, n -> new LongAdder()).increment();
    }

    public void time(String name, long nanos) {
        histograms.computeIfAbsent(name, n -> new Histogram()).record(nanos);
    }

    public void gauge(String name, DoubleSupplier value) {
        gauges.put(name, value);
    }

    public String text() {
        StringBuilder out = new StringBuilder(8192);
        String last = "";
        for (Map.Entry<String, LongAdder> e : new TreeMap<>(counters).entrySet()) {
            last = type(out, last, e.getKey(), "counter");
            out.append(e.getKey()).append(' ').append(e.getValue().sum()).append('\n');
        }
        for (Map.Entry<String, DoubleSupplier> e : new TreeMap<>(gauges).entrySet()) {
            last = type(out, last, e.getKey(), "gauge");
            out.append(e.getKey()).append(' ').append(e.getValue().getAsDouble()).append('\n');
        }
        for (Map.Entry<String, Histogram> e : new TreeMap<>(histograms).entrySet()) {
            String name = e.getKey();
            Histogram h = e.getValue();
            last = type(out, last, name, "histogram");
            long sum = 0;
            for (int i = 0; i <= BOUNDS.length; i++) {
                sum += h.buckets.get(i);
                out.append(name).append("_bucket{le=\"").append(i < BOUNDS.length ? String.valueOf(BOUNDS[i]) : "+Inf").append("\"} ").append(sum).append('\n');
            }
            out.append(name).append("_sum ").append(h.nanos.sum() / 1e9).append('\n').append(name).append("_count ").append(sum).append('\n');
        }
        return out.toString();
    }

    private static String type(StringBuilder out, String last, String key, String kind) {
        int brace = key.indexOf('{');
        String family = brace < 0 ? key : key.substring(0, brace);
        if (!family.equals(last)) out.append("# TYPE ").append(family).append(' ').append(kind).append('\n');
        return family;
    }
}
