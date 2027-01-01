package com.jkbootup.queue.admin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.LongAdder;

/** Counters and histograms in the text format of Prometheus. Gauges are read when somebody asks. The name includes the labels. */
public final class Metrics {
    private static final double[] BOUNDS = {0.0005, 0.001, 0.0025, 0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5};

    private final Map<String, LongAdder> counters = new ConcurrentSkipListMap<>();
    private final Map<String, LatencyHistogram> histograms = new ConcurrentHashMap<>();

    public LongAdder counter(String name) {
        LongAdder known = counters.get(name);
        return known != null ? known : counters.computeIfAbsent(name, n -> new LongAdder());
    }

    public LatencyHistogram histogram(String name) { return histograms.computeIfAbsent(name, n -> new LatencyHistogram()); }

    public static void line(StringBuilder out, String name, Object value) { out.append(name).append(' ').append(value).append('\n'); }

    public void write(StringBuilder out) {
        String family = "";
        for (var e : counters.entrySet()) {
            String now = e.getKey().replaceFirst("\\{.*", "");
            if (!now.equals(family)) out.append("# TYPE ").append(now).append(" counter\n");
            family = now;
            line(out, e.getKey(), e.getValue().sum());
        }
        histograms.forEach((name, h) -> {
            out.append("# TYPE ").append(name).append(" histogram\n");
            for (double b : BOUNDS) line(out, name + "_bucket{le=\"" + b + "\"}", h.atMost((long) (b * 1e9)));
            line(out, name + "_bucket{le=\"+Inf\"}", h.count());
            line(out, name + "_sum", h.sumSeconds());
            line(out, name + "_count", h.count());
        });
    }
}
