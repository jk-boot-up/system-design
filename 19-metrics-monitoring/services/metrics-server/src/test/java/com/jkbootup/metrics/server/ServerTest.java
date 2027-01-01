package com.jkbootup.metrics.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerTest {
    private static final String YAML = """
            store: {block: 2h, downsample: [{resolution: 5m, retention: 90d}]}
            rules:
              interval: 1h
              record: [{name: "job:x:sum", expr: "sum by (job) (x)"}]
              alert: [{name: High, expr: "x > 5", for: 1m}]
            """;
    @TempDir
    Path dir;
    private final HttpClient http = HttpClient.newHttpClient();

    private Main start(String token) throws Exception {
        return new Main(Config.parse(YAML, Map.of("REPLICA", "a")), dir, 0, token, Clock.systemUTC());
    }

    private HttpResponse<String> call(Main m, String method, String path, String body, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + m.port() + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String q(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    @Test
    void whatIsPushedCanBeQueriedAndARetryChangesNothing() throws Exception {
        try (Main m = start(null)) {
            long now = System.currentTimeMillis() / 1000;
            String push = "/api/v1/push?job=backup&instance=db1&time=" + now;
            assertTrue(call(m, "POST", push, "x{part=\"a\"} 7\nx{part=\"b\"} NaN\n", null).body().contains("\"stored\":2"));
            assertTrue(call(m, "POST", push, "x{part=\"a\"} 7\nx{part=\"b\"} NaN\n", null).body().contains("\"duplicate\":2"));
            JsonNode r = new ObjectMapper().readTree(call(m, "GET", "/api/v1/query?query=" + q("x{part=\"a\"}") + "&time=" + now, null, null).body());
            assertEquals("7", r.at("/data/result/0/value/1").asText());
            assertEquals("backup", r.at("/data/result/0/metric/job").asText());
            JsonNode g = new ObjectMapper().readTree(call(m, "GET", "/api/v1/query_range?query=x&step=15s&start=" + (now - 60) + "&end=" + (now + 60), null, null).body());
            assertEquals("matrix", g.at("/data/resultType").asText());
            assertTrue(call(m, "GET", "/api/v1/label/part/values", null, null).body().contains("[\"a\",\"b\"]"));
            assertTrue(call(m, "GET", "/api/v1/status/cardinality", null, null).body().contains("\"name\":\"x\",\"count\":2"));
            assertTrue(call(m, "GET", "/metrics", null, null).body().contains("store_samples_refused_total{reason=\"duplicate\"} 2.0"));
        }
    }

    @Test
    void errorsAreProblemDetails() throws Exception {
        try (Main m = start(null)) {
            HttpResponse<String> r = call(m, "GET", "/api/v1/query?query=" + q("rate(x)"), null, null);
            assertEquals(400, r.statusCode());
            assertEquals("application/problem+json", r.headers().firstValue("Content-Type").orElse(""));
            assertTrue(r.body().contains("needs a range"));
            assertEquals(400, call(m, "GET", "/api/v1/query", null, null).statusCode());
            assertEquals(400, call(m, "POST", "/api/v1/push?job=a&instance=b", "x 1\n", null).statusCode(), "a push without a time cannot be repeated safely");
            assertEquals(404, call(m, "GET", "/nothing", null, null).statusCode());
            assertEquals(405, call(m, "DELETE", "/api/v1/query", null, null).statusCode());
            assertEquals(413, call(m, "POST", "/api/v1/push?job=a&instance=b&time=1", "x".repeat((8 << 20) + 1), null).statusCode());
        }
    }

    @Test
    void theApiAsksForItsTokenAndHealthDoesNot() throws Exception {
        try (Main m = start("secret")) {
            assertEquals(401, call(m, "GET", "/api/v1/labels", null, null).statusCode());
            assertEquals(401, call(m, "GET", "/api/v1/labels", null, "wrong").statusCode());
            assertEquals(200, call(m, "GET", "/api/v1/labels", null, "secret").statusCode());
            assertEquals(200, call(m, "GET", "/health/ready", null, null).statusCode());
        }
    }

    @Test
    void samplesSurviveARestartOfTheServer() throws Exception {
        long now = System.currentTimeMillis() / 1000;
        try (Main m = start(null)) {
            call(m, "POST", "/api/v1/push?job=a&instance=b&time=" + now, "x 1\n", null);
        }
        try (Main m = start(null)) {
            assertTrue(call(m, "GET", "/api/v1/query?query=x&time=" + now, null, null).body().contains("\"1\"]"));
        }
    }

    @Test
    void mistakesInTheConfigurationStopTheStart() {
        for (String bad : new String[]{"stoer: {}", "store: {block: 10}", "store: {block: 7m, downsample: [{resolution: 5m, retention: 1d}]}",
                "rules: {alert: [{name: A, expr: 'x >'}]}", "rules: {alert: [{name: A, expr: x}, {name: A, expr: y}]}", "rules: {alert: [{name: A}]}",
                "scrape: {jobs: [{targets: ['a:1']}]}", "scrape: {interval: 5s, timeout: 6s, jobs: [{job: a, targets: ['a:1']}]}"})
            assertThrows(RuntimeException.class, () -> Config.parse(bad, Map.of()), bad);
    }
}
