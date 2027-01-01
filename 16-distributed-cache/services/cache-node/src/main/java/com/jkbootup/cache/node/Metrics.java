package com.jkbootup.cache.node;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** Counters and one latency histogram per command, written in the Prometheus text format. */
final class Metrics {
    private static final double[] BUCKETS = {0.00005, 0.0001, 0.00025, 0.0005, 0.001, 0.0025, 0.005, 0.01, 0.025, 0.1, 0.5};

    private static final class Histogram {
        final LongAdder[] buckets = new LongAdder[BUCKETS.length + 1];
        final LongAdder nanos = new LongAdder();

        Histogram() {
            for (int i = 0; i < buckets.length; i++) buckets[i] = new LongAdder();
        }
    }

    private final Map<String, Histogram> commands = new ConcurrentHashMap<>();
    final LongAdder errors = new LongAdder(), moved = new LongAdder(), fenced = new LongAdder(), connections = new LongAdder(),
            refusedConnections = new LongAdder(), badPasswords = new LongAdder();

    void command(String name, long nanos) {
        Histogram h = commands.computeIfAbsent(name, n -> new Histogram());
        double seconds = nanos / 1e9;
        int i = 0;
        while (i < BUCKETS.length && seconds > BUCKETS[i]) i++;
        h.buckets[i].increment();
        h.nanos.add(nanos);
    }

    void histograms(StringBuilder sb) {
        sb.append("# TYPE cache_command_seconds histogram\n");
        new TreeMap<>(commands).forEach((name, h) -> {
            long total = 0;
            for (int i = 0; i <= BUCKETS.length; i++) {
                total += h.buckets[i].sum();
                sb.append("cache_command_seconds_bucket{command=\"").append(name).append("\",le=\"")
                        .append(i == BUCKETS.length ? "+Inf" : BUCKETS[i]).append("\"} ").append(total).append('\n');
            }
            sb.append("cache_command_seconds_count{command=\"").append(name).append("\"} ").append(total).append('\n');
            sb.append("cache_command_seconds_sum{command=\"").append(name).append("\"} ").append(h.nanos.sum() / 1e9).append('\n');
        });
    }

    static void counter(StringBuilder sb, String name, long value) {
        sb.append("# TYPE ").append(name).append(" counter\n").append(name).append(' ').append(value).append('\n');
    }

    static void gauge(StringBuilder sb, String name, long value) {
        sb.append("# TYPE ").append(name).append(" gauge\n").append(name).append(' ').append(value).append('\n');
    }
}
