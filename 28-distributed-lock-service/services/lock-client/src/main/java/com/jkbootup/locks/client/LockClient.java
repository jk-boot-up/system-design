package com.jkbootup.locks.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Talks to the cluster: remembers who the leader is, follows a hint to a new one, and repeats a request until it has a definite answer. Repeating is
 * safe because every request of the service may be repeated.
 */
public final class LockClient {
    /** A definite answer: anything but "not the leader" and "outcome unknown". */
    public record Answer(int status, JsonNode body) {
        public String code() {
            return body.path("code").asText("");
        }

        LockException problem() {
            return new LockException(code(), body.path("detail").asText("status " + status));
        }
    }

    static final ObjectMapper JSON = new ObjectMapper();

    private final Map<Integer, String> nodes;
    private final List<Integer> ids;
    private final String token;
    private final HttpClient http;
    private final AtomicInteger leader = new AtomicInteger();

    /** @param nodes addresses as this client sees them, for example {@code 1=http://lock-1:8080,2=http://lock-2:8080} */
    public LockClient(String nodes, String token) {
        this.nodes = new TreeMap<>();
        for (String n : nodes.split(",")) {
            String[] kv = n.trim().split("=", 2);
            this.nodes.put(Integer.parseInt(kv[0]), kv[1]);
        }
        this.ids = new ArrayList<>(this.nodes.keySet());
        this.token = token;
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(500)).build();
        leader.set(ids.get(ThreadLocalRandom.current().nextInt(ids.size())));
    }

    /** Opens a session. Every lock taken through it is released when it is closed, or when this process stops renewing it. */
    public LockSession openSession(String owner, Duration lease) {
        return new LockSession(this, owner, lease);
    }

    static ObjectNode object() {
        return JSON.createObjectNode();
    }

    /** Repeats until there is a definite answer or {@code patience} is over. */
    Answer call(String method, String path, ObjectNode body, Duration timeout, Duration patience) {
        long limit = System.nanoTime() + patience.toNanos();
        String last = "no answer";
        for (int attempt = 0; ; attempt++) {
            int node = leader.get();
            try {
                Answer a = once(node, method, path, body, timeout);
                if (a.status != 421 && a.status != 503) return a;
                last = a.code();
                int hint = a.body.path("leader").asInt();
                if (nodes.containsKey(hint) && hint != node) {
                    leader.set(hint);
                    if (attempt < 3) continue;                      // a fresh hint is worth trying at once
                } else {
                    leader.compareAndSet(node, after(node));
                }
            } catch (IOException e) {
                last = e.toString();
                leader.compareAndSet(node, after(node));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LockException("interrupted", "interrupted while waiting for the lock service");
            }
            if (System.nanoTime() >= limit) throw new LockException("unavailable", "no definite answer in " + patience.toMillis() + " ms: " + last);
            try {
                // Random, so that a thousand clients do not come back in step after a change of leader.
                Thread.sleep(20 + ThreadLocalRandom.current().nextInt(Math.min(400, 40 << Math.min(attempt, 4))));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LockException("interrupted", "interrupted while waiting for the lock service");
            }
        }
    }

    private int after(int node) {
        return ids.get((ids.indexOf(node) + 1) % ids.size());
    }

    private Answer once(int node, String method, String path, ObjectNode body, Duration timeout) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(nodes.get(node) + path)).timeout(timeout)
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body)))
                .build();
        HttpResponse<byte[]> r = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        return new Answer(r.statusCode(), r.body().length == 0 ? JSON.nullNode() : JSON.readTree(r.body()));
    }

    /** The lock as it is now, seen by the leader. */
    public JsonNode look(String lock) {
        return definite(call("GET", "/v1/locks/" + lock, null, Duration.ofSeconds(3), Duration.ofSeconds(15)));
    }

    /** The lock as some node remembers it, possibly a moment out of date. */
    public JsonNode lookLocally(String lock) throws IOException, InterruptedException {
        int node = ids.get(ThreadLocalRandom.current().nextInt(ids.size()));
        return definite(once(node, "GET", "/v1/locks/" + lock + "?consistency=local", null, Duration.ofSeconds(3)));
    }

    static JsonNode definite(Answer a) {
        if (a.status >= 300) throw a.problem();
        return a.body;
    }
}
