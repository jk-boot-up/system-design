package com.jkbootup.kvstore.node;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** Three real nodes in one JVM talking HTTP to each other on random ports; nodes are stopped and restarted to cause failures. */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ThreeNodeClusterIT {
    static final String TOKEN = "test-internal-token";
    static final int[] PORTS = new int[3];
    static final ConfigurableApplicationContext[] NODES = new ConfigurableApplicationContext[3];
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    @BeforeAll
    static void start() throws Exception {
        for (int i = 0; i < 3; i++) try (var s = new ServerSocket(0)) { PORTS[i] = s.getLocalPort(); }
        for (int i = 0; i < 3; i++) startNode(i);
    }

    static void startNode(int i) {
        NODES[i] = new SpringApplicationBuilder(KvNodeApplication.class).run(
                "--server.port=" + PORTS[i], "--kv.node-id=n" + (i + 1),
                "--kv.peers.n1=http://localhost:" + PORTS[0], "--kv.peers.n2=http://localhost:" + PORTS[1], "--kv.peers.n3=http://localhost:" + PORTS[2],
                "--kv.internal-token=" + TOKEN, "--kv.timeout=400ms", "--kv.hint-delivery-interval=PT1S", "--spring.main.banner-mode=off", "--logging.level.root=WARN");
    }

    @AfterAll
    static void stop() {
        for (var n : NODES) if (n != null && n.isActive()) n.close();
    }

    record Reply(int status, String body, String header) {}

    static Reply call(int node, String method, String path, String json) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + PORTS[node] + path)).timeout(Duration.ofSeconds(5));
        if (json != null) b.header("Content-Type", "application/json");
        var r = HTTP.send(b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(r.statusCode(), r.body(), r.headers().firstValue("Retry-After").orElse(""));
    }

    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\":\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    static String key() {
        return "it:" + UUID.randomUUID();
    }

    static String putBody(String value, String context) {
        return "{\"value\":\"" + value + "\"" + (context == null ? "" : ",\"context\":\"" + context + "\"") + "}";
    }

    @Test @Order(1)
    void aValueWrittenToOneNodeIsReadFromEveryNode() throws Exception {
        String k = key();
        assertThat(call(0, "PUT", "/api/v1/kv/" + k, putBody("hello", null)).status()).isEqualTo(200);
        for (int n = 0; n < 3; n++) {
            Reply r = call(n, "GET", "/api/v1/kv/" + k, null);
            assertThat(r.status()).isEqualTo(200);
            assertThat(r.body()).contains("\"value\":\"hello\"").contains("\"conflict\":false");
        }
        assertThat(call(1, "GET", "/api/v1/kv/never-written", null).status()).isEqualTo(404);
    }

    @Test @Order(2)
    void concurrentWritesAreReportedAsAConflictUntilTheClientMerges() throws Exception {
        String k = key();
        call(0, "PUT", "/api/v1/kv/" + k, putBody("base", null));
        String ctx = field(call(0, "GET", "/api/v1/kv/" + k, null).body(), "context");
        call(1, "PUT", "/api/v1/kv/" + k, putBody("left", ctx));
        call(2, "PUT", "/api/v1/kv/" + k, putBody("right", ctx));
        Reply conflict = call(0, "GET", "/api/v1/kv/" + k, null);
        assertThat(conflict.body()).contains("\"conflict\":true").contains("\"value\":\"left\"").contains("\"value\":\"right\"");
        call(0, "PUT", "/api/v1/kv/" + k, putBody("merged", field(conflict.body(), "context")));
        assertThat(call(2, "GET", "/api/v1/kv/" + k, null).body()).contains("\"conflict\":false").contains("\"value\":\"merged\"");
    }

    @Test @Order(3)
    void theClusterSurvivesOneNodeDownAndTheReturningNodeIsRepairedByAread() throws Exception {
        NODES[2].close();                                                      // node 3 dies
        String k = key();
        Reply put = call(0, "PUT", "/api/v1/kv/" + k, putBody("while-n3-is-down", null));
        assertThat(put.status()).as(put.body()).isEqualTo(200);                // 2 of 3 replicas acknowledge: W = 2
        assertThat(call(1, "GET", "/api/v1/kv/" + k, null).body()).contains("while-n3-is-down");

        startNode(2);                                                          // node 3 returns, empty
        assertThat(call(2, "GET", "/internal/v1/kv/" + k, null).status()).isEqualTo(403);   // internal API needs the token
        var internal = HttpRequest.newBuilder(URI.create("http://localhost:" + PORTS[2] + "/internal/v1/kv/" + k)).header("X-Internal-Token", TOKEN).build();
        assertThat(HTTP.send(internal, HttpResponse.BodyHandlers.ofString()).body()).isEqualTo("[]");   // it has not seen the write

        call(0, "GET", "/api/v1/kv/" + k, null);                               // a read through any node repairs it
        String repaired = "";
        for (int i = 0; i < 20 && !repaired.contains("while-n3-is-down"); i++) {
            Thread.sleep(100);
            repaired = HTTP.send(internal, HttpResponse.BodyHandlers.ofString()).body();
        }
        assertThat(repaired).contains("while-n3-is-down");
    }

    @Test @Order(4)
    void withTwoNodesDownReadsAndWritesAreRefusedHonestly() throws Exception {
        NODES[1].close();
        NODES[2].close();
        try {
            Reply get = call(0, "GET", "/api/v1/kv/" + key(), null);
            assertThat(get.status()).isEqualTo(503);
            assertThat(get.body()).contains("QUORUM_NOT_REACHED");
            assertThat(get.header()).isEqualTo("1");
            assertThat(call(0, "PUT", "/api/v1/kv/" + key(), putBody("x", null)).status()).isEqualTo(503);
        } finally {
            startNode(1);
            startNode(2);
        }
    }

    @Test @Order(5)
    void deletesWorkAndBadInputIsRejected() throws Exception {
        String k = key();
        call(0, "PUT", "/api/v1/kv/" + k, putBody("v", null));
        String ctx = field(call(0, "GET", "/api/v1/kv/" + k, null).body(), "context");
        assertThat(call(1, "DELETE", "/api/v1/kv/" + k + "?context=" + URLEncoder.encode(ctx, StandardCharsets.UTF_8), null).status()).isEqualTo(204);
        assertThat(call(2, "GET", "/api/v1/kv/" + k, null).status()).isEqualTo(404);

        assertThat(call(0, "GET", "/api/v1/kv/bad%20key", null).status()).isEqualTo(400);
        assertThat(call(0, "PUT", "/api/v1/kv/" + key(), "{\"value\":\"x\",\"ttlSeconds\":0}").status()).isEqualTo(400);
        assertThat(call(0, "PUT", "/api/v1/kv/" + key(), "{\"value\":\"" + "x".repeat(1_048_577) + "\"}").status()).isEqualTo(413);
        assertThat(call(0, "PUT", "/api/v1/kv/" + key(), "{\"value\":\"x\",\"context\":\"garbage\"}").status()).isEqualTo(400);
        assertThat(call(0, "GET", "/actuator/health", null).status()).isEqualTo(200);
    }
}
