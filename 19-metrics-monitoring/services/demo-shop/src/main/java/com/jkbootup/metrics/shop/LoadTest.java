package com.jkbootup.metrics.shop;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pushes the samples of many made-up machines as fast as the server takes them while others look at graphs, and reports what both sides
 * felt. Usage: LoadTest {@code <server url> <seconds> <machines> <series per machine> <pushers> <viewers>}.
 */
public final class LoadTest {
    private static final Map<String, String> GRAPHS = new TreeMap<>(Map.of(
            "one number, 1 machine", "node_temperature{core=\"0\",instance=\"m1\"}",
            "rate of 1 machine, summed", "sum by (mode) (rate(node_work_total{instance=\"m1\"}[1m]))",
            "rate of all machines, summed", "sum by (mode) (rate(node_work_total[1m]))"));

    private LoadTest() {
    }

    public static void main(String[] a) throws Exception {
        String base = a[0];
        int seconds = Integer.parseInt(a[1]), machines = Integer.parseInt(a[2]), series = Integer.parseInt(a[3]), pushers = Integer.parseInt(a[4]), viewers = Integer.parseInt(a[5]);
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
        // Each round moves the pretended clock on by 15 s, starting far enough back that it does not reach the present.
        long start = System.currentTimeMillis() / 1000 - 60 * 86_400, end = System.nanoTime() + seconds * 1_000_000_000L;
        AtomicLong stored = new AtomicLong(), failed = new AtomicLong(), newest = new AtomicLong(start);
        Map<String, ConcurrentLinkedQueue<Double>> times = new ConcurrentHashMap<>();
        Thread[] threads = new Thread[pushers + viewers];
        for (int i = 0; i < pushers; i++) {
            int me = i;
            threads[i] = Thread.ofPlatform().start(() -> {
                for (long round = 0; System.nanoTime() < end; round++) {
                    long t = start + round * 15;
                    for (int m = me; m < machines; m += pushers) {
                        String url = base + "/api/v1/push?job=fleet&instance=m" + m + "&time=" + t;
                        HttpRequest r = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).POST(HttpRequest.BodyPublishers.ofString(Fleet.text(m, series, t * 1000))).build();
                        String body = timed(http, r, "push of " + series + " samples", times, failed);
                        if (body != null) stored.addAndGet(number(body, "stored"));
                    }
                    newest.accumulateAndGet(t, Math::max);
                }
            });
        }
        for (int i = 0; i < viewers; i++) {
            threads[pushers + i] = Thread.ofPlatform().start(() -> {
                while (System.nanoTime() < end) for (var g : GRAPHS.entrySet()) {
                    long to = newest.get();
                    String url = base + "/api/v1/query_range?step=15&start=" + Math.max(start, to - 900) + "&end=" + to + "&query=" + URLEncoder.encode(g.getValue(), StandardCharsets.UTF_8);
                    timed(http, HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build(), "graph: " + g.getKey(), times, failed);
                    pause(200);
                }
            });
        }
        for (Thread t : threads) t.join();
        System.out.printf("%d machines × %d series, %d pushers, %d viewers, %d s%n", machines, series, pushers, viewers, seconds);
        System.out.printf("samples stored: %,d = %,d a second; failed requests: %d%n", stored.get(), stored.get() / seconds, failed.get());
        System.out.printf("%-40s %8s %8s %8s %8s%n", "milliseconds", "count", "p50", "p95", "p99");
        for (var e : new TreeMap<>(times).entrySet()) {
            double[] v = e.getValue().stream().mapToDouble(Double::doubleValue).sorted().toArray();
            System.out.printf("%-40s %8d %8.1f %8.1f %8.1f%n", e.getKey(), v.length, at(v, 0.5), at(v, 0.95), at(v, 0.99));
        }
        System.exit(failed.get() == 0 && stored.get() > 0 ? 0 : 1);
    }

    private static String timed(HttpClient http, HttpRequest r, String name, Map<String, ConcurrentLinkedQueue<Double>> times, AtomicLong failed) {
        long t = System.nanoTime();
        try {
            HttpResponse<String> a = http.send(r, HttpResponse.BodyHandlers.ofString());
            times.computeIfAbsent(name, k -> new ConcurrentLinkedQueue<>()).add((System.nanoTime() - t) / 1e6);
            if (a.statusCode() == 200) return a.body();
            if (failed.getAndIncrement() < 3) System.err.println(a.statusCode() + " " + a.body());
        } catch (IOException e) {
            if (failed.getAndIncrement() < 3) System.err.println(name + ": " + e);
            pause(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static long number(String json, String field) {
        int at = json.indexOf("\"" + field + "\":") + field.length() + 3, end = at;
        while (Character.isDigit(json.charAt(end))) end++;
        return Long.parseLong(json.substring(at, end));
    }

    static double at(double[] sorted, double q) {
        return sorted.length == 0 ? Double.NaN : sorted[(int) Math.min(sorted.length - 1, Math.ceil(q * sorted.length) - 1)];
    }
}
