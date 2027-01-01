package com.jkbootup.metrics.shop;

import java.util.Map;
import java.util.TreeMap;
import java.util.random.RandomGenerator;

/**
 * Pretended customers and the metrics that a real shop would report about them: a counter by route and code, a histogram of durations
 * and a gauge. Nothing is served; {@link #advance} rolls the dice for the requests of a stretch of time.
 */
final class ShopMetrics {
    static final double[] LIMITS = {0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5};
    private static final String[] ROUTES = {"/products", "/cart", "/checkout"};
    private static final double[] SHARE = {0.7, 0.95, 1.0}, TYPICAL_MS = {12, 25, 60};

    private final RandomGenerator random;
    private final Map<String, Long> requests = new TreeMap<>();
    private final long[][] buckets = new long[ROUTES.length][LIMITS.length + 1];
    private final double[] sums = new double[ROUTES.length];
    private double owed;
    private int userLabels, carts = 40;

    ShopMetrics(RandomGenerator random) {
        this.random = random;
    }

    synchronized void advance(double seconds, Faults f) {
        owed += seconds * f.requestsPerSecond();
        for (; owed >= 1; owed--) one(f);
        userLabels = f.userLabels();
        carts = Math.max(0, Math.min(500, carts + random.nextInt(7) - 3));
    }

    private void one(Faults f) {
        double dice = random.nextDouble();
        int route = 0;
        while (dice > SHARE[route]) route++;
        // Durations have a long tail: most are near the typical value, a few are ten times that.
        double seconds = TYPICAL_MS[route] * Math.exp(0.6 * random.nextGaussian()) / 1000 + (route == 2 ? f.extraLatencyMs() / 1000 : 0);
        String code = random.nextDouble() < f.errorRate() ? "500" : "200";
        requests.merge("route=\"" + ROUTES[route] + "\",code=\"" + code + "\"", 1L, Long::sum);
        int b = 0;
        while (b < LIMITS.length && seconds > LIMITS[b]) b++;
        buckets[route][b]++;
        sums[route] += seconds;
    }

    synchronized String text() {
        StringBuilder o = new StringBuilder("# HELP http_requests_total Requests by route and status code.\n# TYPE http_requests_total counter\n");
        requests.forEach((k, v) -> o.append("http_requests_total{").append(k).append("} ").append(v).append('\n'));
        o.append("# HELP http_request_duration_seconds Time to answer.\n# TYPE http_request_duration_seconds histogram\n");
        for (int r = 0; r < ROUTES.length; r++) {
            long sum = 0;
            for (int b = 0; b <= LIMITS.length; b++) {
                sum += buckets[r][b];                                // each bucket includes the smaller ones
                o.append("http_request_duration_seconds_bucket{route=\"").append(ROUTES[r]).append("\",le=\"")
                        .append(b == LIMITS.length ? "+Inf" : String.valueOf(LIMITS[b])).append("\"} ").append(sum).append('\n');
            }
            o.append("http_request_duration_seconds_sum{route=\"").append(ROUTES[r]).append("\"} ").append(sums[r]).append('\n');
            o.append("http_request_duration_seconds_count{route=\"").append(ROUTES[r]).append("\"} ").append(sum).append('\n');
        }
        o.append("# HELP open_carts Carts with something in them.\n# TYPE open_carts gauge\nopen_carts ").append(carts).append('\n');
        if (userLabels > 0) {                                        // the classic mistake: one series per customer
            o.append("# TYPE logins_total counter\n");
            for (int u = 0; u < userLabels; u++) o.append("logins_total{user_id=\"u").append(u).append("\"} 1\n");
        }
        return o.toString();
    }
}
