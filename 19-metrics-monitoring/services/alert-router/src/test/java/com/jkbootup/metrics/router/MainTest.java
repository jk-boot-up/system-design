package com.jkbootup.metrics.router;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MainTest {
    @TempDir
    Path dir;

    private static int post(int port, String path, String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    void anAlertReachesAPagerThatIsBrokenAtFirst() throws Exception {
        BlockingQueue<String> keys = new LinkedBlockingQueue<>();
        int[] status = {500};
        HttpServer pager = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 5);
        pager.createContext("/", x -> {
            try (x) {
                keys.add(x.getRequestHeaders().getFirst("Idempotency-Key"));
                x.sendResponseHeaders(status[0], -1);
                status[0] = 200;
            }
        });
        pager.start();
        Settings s = new Settings("replica", List.of("alertname"), 0, 100, 60_000, 100, 1000, Map.of("p", "http://127.0.0.1:" + pager.getAddress().getPort() + "/"), "p", List.of(), List.of());
        try (Main m = new Main(s, dir.resolve("state.json"), 0, Clock.systemUTC())) {
            assertEquals(200, post(m.port(), "/api/v1/alerts", "[{\"labels\":{\"alertname\":\"A\"},\"startsAt\":\"2026-01-01T00:00:00Z\",\"endsAt\":\"2099-01-01T00:00:00Z\"}]"));
            String one = keys.poll(5, TimeUnit.SECONDS), two = keys.poll(5, TimeUnit.SECONDS);
            assertNotNull(one);
            assertEquals(one, two);
            assertEquals(400, post(m.port(), "/api/v1/alerts", "[{\"labels\":{}}]"));
            assertEquals(400, post(m.port(), "/api/v1/alerts", "nonsense"));
            assertEquals(400, post(m.port(), "/api/v1/silences", "{\"match\":{},\"minutes\":5,\"by\":\"a\",\"reason\":\"b\"}"));
            assertEquals(201, post(m.port(), "/api/v1/silences", "{\"match\":{\"alertname\":\"A\"},\"minutes\":5,\"by\":\"a\",\"reason\":\"b\"}"));
        } finally {
            pager.stop(0);
        }
        assertTrue(java.nio.file.Files.readString(dir.resolve("state.json")).contains("\"silences\":{\""));
    }
}
