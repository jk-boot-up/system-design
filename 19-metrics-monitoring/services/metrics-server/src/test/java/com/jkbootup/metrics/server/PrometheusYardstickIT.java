package com.jkbootup.metrics.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.query.Engine;
import com.jkbootup.metrics.query.Row;
import com.jkbootup.metrics.query.Value;
import com.jkbootup.metrics.scrape.ExpositionParser;
import com.jkbootup.metrics.storage.Head;
import com.jkbootup.metrics.storage.StoreOptions;
import com.jkbootup.metrics.storage.Tsdb;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The same samples in a real Prometheus: every query of the list must give the same series and the same numbers. */
@Tag("containers")
class PrometheusYardstickIT {
    private static final String[] QUERIES = {
            "work_total", "rate(work_total[1m])", "rate(work_total[5m])", "increase(work_total[90s])", "irate(work_total[1m])",
            "sum by (job) (rate(work_total[2m]))", "sum without (instance) (rate(work_total[2m]))", "avg(temp)", "max by (job) (temp)", "min(temp)", "count by (job) (temp)",
            "delta(temp[5m])", "avg_over_time(temp[3m])", "max_over_time(temp[3m])", "min_over_time(temp[3m])", "sum_over_time(temp[3m])", "count_over_time(temp[3m])",
            "last_over_time(temp[3m])", "histogram_quantile(0.95, sum by (le) (rate(took_seconds_bucket[5m])))",
            "histogram_quantile(0.5, rate(took_seconds_bucket[5m]))", "quantile(0.9, temp)", "temp > 50", "temp > bool 50", "temp / on(instance, job) work_total",
            "topk(2, temp)", "bottomk(1, temp)", "temp offset 10m", "work_total{job=~\"a|b\", instance!=\"i1\"}", "work_total{job!~\"a\"}", "absent(nothing{x=\"1\"})",
            "temp and temp > 50", "temp unless temp > 50", "temp > 55 or temp < 45", "-temp", "abs(temp - 50)", "(temp + 1) * 2 - temp % 7", "rate(gappy_total[2m])", "gappy_total"};

    @TempDir
    Path dir;

    @Test
    void everyAnswerIsTheSame() throws Exception {
        long start = System.currentTimeMillis() / 15_000 * 15_000 - 6 * 3_600_000, end = start + 3_600_000;
        TreeMap<String, StringBuilder> text = new TreeMap<>();
        ObjectMapper json = new ObjectMapper();
        try (Tsdb db = new Tsdb(dir, StoreOptions.defaults().withBlock(Duration.ofMinutes(10), List.of()), Clock.systemUTC())) {
            Random r = new Random(5);
            Map<String, Double> counters = new HashMap<>();
            for (long t = start; t < end; t += 15_000) {
                Head.Batch b = new Head.Batch();
                for (String target : new String[]{"job=\"a\",instance=\"i1\"", "job=\"a\",instance=\"i2\"", "job=\"b\",instance=\"i1\"", "job=\"c\",instance=\"i4\""}) {
                    if (r.nextInt(80) == 0) counters.keySet().removeIf(k -> k.contains(target));       // this process restarts
                    add(text, b, "work_total{" + target + "}", t + r.nextInt(40), counters.merge("work_total{" + target + "}", (double) r.nextInt(100), Double::sum));
                    add(text, b, "temp{" + target + "}", t, 50 + Math.round(r.nextGaussian() * 80) / 10.0);
                    double below = 0;
                    for (String le : new String[]{"0.1", "0.5", "2.5", "+Inf"}) {
                        below += r.nextInt(6);
                        String k = "took_seconds_bucket{" + target + ",le=\"" + le + "\"}";
                        add(text, b, k, t, counters.merge(k, below, Double::sum));
                    }
                    if ((t - start) / 600_000 % 2 == 0) add(text, b, "gappy_total{" + target + "}", t, counters.merge("gappy{" + target, 3.0, Double::sum));
                }
                db.append(b);
            }
            db.maintain();
            StringBuilder file = new StringBuilder();
            text.values().forEach(file::append);
            file.append("# EOF\n");
            try (GenericContainer<?> prometheus = new GenericContainer<>(DockerImageName.parse("prom/prometheus:v3.15.1"))) {
                prometheus.withCopyToContainer(Transferable.of(file.toString()), "/tmp/samples.txt").withExposedPorts(9090)
                        .withCreateContainerCmdModifier(c -> c.withEntrypoint("sh", "-c", "promtool tsdb create-blocks-from openmetrics /tmp/samples.txt /prometheus "
                                + "&& exec prometheus --config.file=/etc/prometheus/prometheus.yml --storage.tsdb.path=/prometheus --storage.tsdb.retention.time=10y"))
                        .waitingFor(Wait.forHttp("/-/ready").forPort(9090)).withStartupTimeout(Duration.ofMinutes(2)).start();
                String base = "http://" + prometheus.getHost() + ":" + prometheus.getMappedPort(9090);
                Engine engine = new Engine(db, 10_000_000, 60_000);
                HttpClient http = HttpClient.newHttpClient();
                List<String> wrong = new ArrayList<>();
                int numbers = 0;
                for (String q : QUERIES) {
                    long from = start + 900_000, step = 37_000;
                    String url = base + "/api/v1/query_range?query=" + URLEncoder.encode(q, StandardCharsets.UTF_8) + "&start=" + from / 1000.0 + "&end=" + (end + 200_000) / 1000.0 + "&step=" + step / 1000.0;
                    JsonNode a = json.readTree(http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString()).body());
                    assertEquals("success", a.path("status").asText(), q + ": " + a);
                    Map<String, Double> theirs = new TreeMap<>(), ours = new TreeMap<>();
                    for (JsonNode s : a.at("/data/result")) {
                        TreeMap<String, String> m = new TreeMap<>();
                        s.path("metric").properties().forEach(e -> m.put(e.getKey(), e.getValue().asText()));
                        for (JsonNode p : s.path("values")) theirs.put(Labels.of(m) + "@" + Math.round(p.get(0).asDouble() * 1000), number(p.get(1).asText()));
                    }
                    Engine.Result mine = engine.range(q, from, end + 200_000, step);
                    for (Row row : ((Value.Vector) mine.value()).rows()) row.has().stream().forEach(i -> ours.put(row.labels() + "@" + mine.times()[i], row.values()[i]));
                    numbers += theirs.size();
                    String difference = compare(theirs, ours);
                    if (!difference.isEmpty()) wrong.add(q + ": " + difference);
                }
                System.out.printf("YARDSTICK prometheus: %d queries, %d numbers compared, %d queries differ%n", QUERIES.length, numbers, wrong.size());
                assertEquals(List.of(), wrong);
                assertTrue(numbers > 3000);
            }
        }
    }

    private static void add(TreeMap<String, StringBuilder> text, Head.Batch b, String series, long t, double v) {
        // The file format wants all lines of a metric together.
        text.computeIfAbsent(series.substring(0, series.indexOf('{')), k -> new StringBuilder()).append(series).append(' ').append(v).append(' ').append(t / 1000.0).append('\n');
        b.add(Labels.of(ExpositionParser.labels(series)), t, v);
    }

    private static double number(String s) {
        return s.equals("+Inf") ? Double.POSITIVE_INFINITY : s.equals("-Inf") ? Double.NEGATIVE_INFINITY : Double.parseDouble(s);
    }

    private static String compare(Map<String, Double> theirs, Map<String, Double> ours) {
        List<String> out = new ArrayList<>();
        theirs.forEach((k, v) -> {
            Double o = ours.get(k);
            boolean same = o != null && (Double.compare(o, v) == 0 || Math.abs(o - v) <= Math.max(1e-9, Math.abs(v) * 1e-9));
            if (!same) out.add(k + " theirs " + v + " ours " + o);
        });
        ours.keySet().stream().filter(k -> !theirs.containsKey(k)).forEach(k -> out.add(k + " only ours"));
        return out.isEmpty() ? "" : out.size() + " differences, " + Arrays.toString(out.stream().limit(3).toArray());
    }
}
