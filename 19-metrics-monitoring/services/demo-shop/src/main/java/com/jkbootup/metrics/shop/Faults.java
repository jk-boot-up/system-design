package com.jkbootup.metrics.shop;

/** What is wrong with the shop at the moment. Changed over HTTP to tell the stories of the demo. */
record Faults(double errorRate, double extraLatencyMs, boolean down, int userLabels, double requestsPerSecond) {
    static final Faults NONE = new Faults(0.002, 0, false, 0, 50);

    Faults {
        if (!(errorRate >= 0 && errorRate <= 1)) throw new IllegalArgumentException("errorRate must be between 0 and 1");
        if (!(extraLatencyMs >= 0 && extraLatencyMs <= 60_000)) throw new IllegalArgumentException("latencyMs must be between 0 and 60000");
        if (userLabels < 0 || userLabels > 200_000) throw new IllegalArgumentException("users must be between 0 and 200000");
        if (!(requestsPerSecond >= 0 && requestsPerSecond <= 5000)) throw new IllegalArgumentException("rps must be between 0 and 5000");
    }
}
