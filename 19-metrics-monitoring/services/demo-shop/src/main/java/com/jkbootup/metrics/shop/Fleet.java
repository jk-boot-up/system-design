package com.jkbootup.metrics.shop;

/**
 * A made-up machine with any number of series, for load tests. Values depend only on the machine, the series and the time, so nothing
 * is stored here and a check can compute what it should find.
 */
final class Fleet {
    private Fleet() {
    }

    static String text(int machine, int series, long nowMs) {
        StringBuilder b = new StringBuilder(series * 56);
        long s = nowMs / 1000;
        for (int i = 0; i < series; i++) {
            if (i % 4 == 3) b.append("node_temperature{core=\"").append(i / 4).append("\"} ").append(gauge(machine, i, s));
            else b.append("node_work_total{core=\"").append(i / 4).append("\",mode=\"").append(i % 4 == 0 ? "user" : i % 4 == 1 ? "system" : "idle").append("\"} ")
                    .append(counter(machine, i, s));
            b.append('\n');
        }
        return b.toString();
    }

    static long counter(int machine, int i, long second) {
        return second % 1_000_000 * (1 + (machine * 31 + i) % 9);
    }

    static double gauge(int machine, int i, long second) {
        return Math.round((50 + 10 * Math.sin((second + machine * 7 + i) / 60.0)) * 10) / 10.0;
    }
}
