package com.jkbootup.kvstore.node;

import com.jkbootup.kvstore.core.Peer;
import com.jkbootup.kvstore.core.PeerUnavailableException;
import com.jkbootup.kvstore.core.Versioned;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Another node over HTTP. Any failure (refused, timed out, non-2xx) means "unavailable" to the coordinator. */
final class HttpPeer implements Peer {
    record HintRequest(String target, String key, VersionedDto version) {}

    private final String id;
    private final String baseUrl;
    private final HttpClient client;
    private final ObjectMapper json;
    private final Duration timeout;
    private final String token;

    HttpPeer(String id, String baseUrl, HttpClient client, ObjectMapper json, Duration timeout, String token) {
        this.id = id;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.client = client;
        this.json = json;
        this.timeout = timeout;
        this.token = token;
    }

    @Override public String id() { return id; }

    @Override
    public List<Versioned> get(String key) throws PeerUnavailableException {
        HttpResponse<String> r = send(request("/internal/v1/kv/" + enc(key)).GET().build());
        try {
            List<VersionedDto> dtos = json.readValue(r.body(), new TypeReference<List<VersionedDto>>() {});
            return dtos.stream().map(VersionedDto::toVersioned).toList();
        } catch (RuntimeException e) {
            throw new PeerUnavailableException(id + " sent an unreadable answer", e);
        }
    }

    @Override
    public void put(String key, Versioned version) throws PeerUnavailableException {
        send(request("/internal/v1/kv/" + enc(key)).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(VersionedDto.of(version)))).build());
    }

    @Override
    public void hint(String target, String key, Versioned version) throws PeerUnavailableException {
        send(request("/internal/v1/hints").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(new HintRequest(target, key, VersionedDto.of(version))))).build());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(timeout).header("X-Internal-Token", token);
    }

    private HttpResponse<String> send(HttpRequest request) throws PeerUnavailableException {
        try {
            HttpResponse<String> r = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() / 100 != 2) throw new PeerUnavailableException(id + " answered " + r.statusCode());
            return r;
        } catch (java.io.IOException e) {
            throw new PeerUnavailableException(id + " unreachable: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PeerUnavailableException(id + " interrupted", e);
        }
    }

    private static String enc(String key) {
        return URLEncoder.encode(key, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
