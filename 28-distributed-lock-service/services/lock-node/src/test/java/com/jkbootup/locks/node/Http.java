package com.jkbootup.locks.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

/** A small test client: finds the leader, repeats requests while there is none. */
final class Http {
    static final String TOKEN = "test-token-for-everything";
    static final ObjectMapper JSON = new ObjectMapper();

    record Answer(int status, JsonNode body) {
        String code() {
            return body.path("code").asText();
        }
    }

    final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(500)).build();
    private final Supplier<List<String>> nodes;

    Http(Supplier<List<String>> nodes) {
        this.nodes = nodes;
    }

    Answer send(String base, String token, String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(40))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Answer(r.statusCode(), r.body().isEmpty() ? JSON.nullNode() : JSON.readTree(r.body()));
    }

    Answer any(String method, String path, String body) throws InterruptedException {
        long limit = System.nanoTime() + 30_000_000_000L;
        while (System.nanoTime() < limit) {
            for (String n : nodes.get()) {
                try {
                    Answer a = send(n, TOKEN, method, path, body);
                    if (a.status != 421 && a.status != 503) return a;
                } catch (IOException e) {
                    // that node is down
                }
            }
            Thread.sleep(50);
        }
        throw new AssertionError("no node answered " + method + " " + path);
    }

    String leader() throws InterruptedException {
        long limit = System.nanoTime() + 30_000_000_000L;
        while (System.nanoTime() < limit) {
            for (String n : nodes.get()) {
                try {
                    Answer a = send(n, null, "GET", "/v1/status", null);
                    if (a.body.path("role").asText().equals("leader") && a.body.path("ready").asBoolean()) return n;
                } catch (IOException e) {
                    // that node is down
                }
            }
            Thread.sleep(50);
        }
        throw new AssertionError("no leader");
    }

    void open(String session, int ttl) throws InterruptedException {
        Answer a = any("PUT", "/v1/sessions/" + session, "{\"owner\":\"" + session + "\",\"ttlMs\":" + ttl + "}");
        if (a.status > 201) throw new AssertionError(a);
    }

    Answer acquire(String session, long request, String lock, long wait) throws InterruptedException {
        return any("POST", "/v1/locks/" + lock + "/acquire", "{\"session\":\"" + session + "\",\"request\":" + request + ",\"waitMs\":" + wait + "}");
    }

    Answer release(String session, String lock, long token) throws InterruptedException {
        return any("POST", "/v1/locks/" + lock + "/release", "{\"session\":\"" + session + "\",\"token\":" + token + "}");
    }
}
