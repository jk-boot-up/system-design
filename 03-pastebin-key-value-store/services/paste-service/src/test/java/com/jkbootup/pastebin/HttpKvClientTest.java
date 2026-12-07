package com.jkbootup.pastebin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class HttpKvClientTest {
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private String serve(int status, String body, AtomicInteger hits) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            hits.incrementAndGet();
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
            if (b.length > 0) ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private HttpKvClient client(String... urls) {
        return new HttpKvClient(new PasteProperties(List.of(urls), Duration.ofMillis(800), 1024, Duration.ofDays(7), Duration.ofDays(365), "http://x"));
    }

    private static final String DEAD = "http://127.0.0.1:1";      // nothing listens: connection refused

    @Test
    void failsOverFromADeadNodeToAWorkingOne() throws Exception {
        var hits = new AtomicInteger();
        String good = serve(200, "{\"key\":\"k\",\"versions\":[{\"value\":\"v\",\"writtenAtMs\":1}],\"context\":\"n1:1\",\"conflict\":false}", hits);
        for (var c : List.of(client(DEAD, good), client(good, DEAD))) {                     // either order works
            var entry = c.get("k").orElseThrow();
            assertThat(entry.versions()).containsExactly("v");
            assertThat(entry.context()).isEqualTo("n1:1");
        }
    }

    @Test
    void aNodeThatCannotReachAQuorumIsSkipped() throws Exception {
        var bad = new AtomicInteger();
        String unavailable = serve(503, "{\"code\":\"QUORUM_NOT_REACHED\"}", bad);
        HttpServer first = server;
        var good = new AtomicInteger();
        String ok = serve(200, "{\"key\":\"k\",\"versions\":[{\"value\":\"v\",\"writtenAtMs\":1}],\"context\":\"c\",\"conflict\":false}", good);
        try {
            assertThat(client(unavailable, ok).get("k")).isPresent();
            assertThat(client(unavailable, ok).get("k")).isPresent();
            assertThat(bad.get()).isGreaterThanOrEqualTo(1);
        } finally {
            first.stop(0);
        }
    }

    @Test
    void notFoundIsEmptyNotAnErrorAndIsNotRetriedOnOtherNodes() throws Exception {
        var hits = new AtomicInteger();
        String url = serve(404, "{\"code\":\"KEY_NOT_FOUND\"}", hits);
        assertThat(client(url, url).get("missing")).isEmpty();
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void aClientErrorIsNotRetriedElsewhere() throws Exception {
        var hits = new AtomicInteger();
        String url = serve(400, "{\"code\":\"INVALID_KEY\"}", hits);
        assertThatThrownBy(() -> client(url, url).put("k", "v", 0, null)).isNotInstanceOf(KvClient.Unavailable.class);
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void allNodesDownIsReportedAsUnavailable() {
        assertThatThrownBy(() -> client(DEAD, DEAD).get("k")).isInstanceOf(KvClient.Unavailable.class);
    }
}
