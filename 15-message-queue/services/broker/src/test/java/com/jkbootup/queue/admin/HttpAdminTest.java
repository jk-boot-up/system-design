package com.jkbootup.queue.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.queue.broker.Broker;
import com.jkbootup.queue.cluster.Controller;
import com.jkbootup.queue.net.Secrets;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** One broker, one controller, and everything the admin side answers. */
class HttpAdminTest {
    private static final String TOKEN = "an-admin-token-for-tests";
    private final HttpClient http = HttpClient.newHttpClient();
    private int port;

    private HttpResponse<String> call(String method, String path, String token, String body) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void topicsHealthAndMetrics(@TempDir Path dir) throws Exception {
        var secrets = new Secrets("the-secret-of-the-clients", "the-secret-of-the-cluster");
        try (var controller = new Controller(new Controller.Settings(0, dir.resolve("c"), 2000, 100, 0, 1, 1), secrets, Clock.systemUTC());
             var broker = new Broker(new Broker.Settings(1, 0, dir.resolve("b"), "localhost", controller.port(), "localhost", "localhost", 0, "z", false, true, 1000, 1000, 1000, 1 << 20), secrets, Clock.systemUTC(), e -> { throw e; });
             var admin = HttpAdmin.forBroker(0, TOKEN, broker)) {
            port = admin.port();
            for (int i = 0; i < 100 && call("GET", "/health/ready", null, null).statusCode() != 200; i++) Thread.sleep(50);
            assertEquals(200, call("GET", "/health/ready", null, null).statusCode());

            String wish = "{\"name\":\"t\",\"partitions\":2,\"replicationFactor\":1}";
            assertEquals(401, call("POST", "/api/v1/topics", null, wish).statusCode());
            assertEquals(401, call("POST", "/api/v1/topics", TOKEN + "x", wish).statusCode());
            assertEquals(201, call("POST", "/api/v1/topics", TOKEN, wish).statusCode());
            var again = call("POST", "/api/v1/topics", TOKEN, wish);
            assertEquals(409, again.statusCode());
            assertEquals("application/problem+json", again.headers().firstValue("Content-Type").orElseThrow());
            assertEquals(400, call("POST", "/api/v1/topics", TOKEN, "{\"nam\":\"t\"}").statusCode());
            assertEquals(400, call("POST", "/api/v1/topics", TOKEN, "not json").statusCode());
            assertEquals(400, call("POST", "/api/v1/topics", TOKEN, "{\"name\":\"a/b\",\"replicationFactor\":1}").statusCode());
            assertEquals(413, call("POST", "/api/v1/topics", TOKEN, "x".repeat(20_000)).statusCode());
            assertEquals(405, call("GET", "/api/v1/topics", null, null).statusCode());

            assertTrue(call("GET", "/api/v1/partitions", null, null).body().contains("\"role\":\"leader\""));
            assertTrue(call("GET", "/api/v1/partitions/t/0/segments", null, null).body().startsWith("[{\"baseOffset\":0"));
            assertEquals(404, call("GET", "/api/v1/partitions/none/0/segments", null, null).statusCode());
            String metrics = call("GET", "/metrics", null, null).body();
            assertTrue(metrics.contains("queue_partitions_led 3\n"), "two and the partition for positions: " + metrics);
            assertTrue(metrics.contains("queue_under_replicated_partitions 0\n"));
        }
    }
}
