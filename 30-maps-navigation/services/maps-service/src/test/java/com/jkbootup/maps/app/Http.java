package com.jkbootup.maps.app;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/** A plain client for tests: nothing between the test and the wire. */
public final class Http {
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    public static final JsonMapper JSON = JsonMapper.builder().build();
    public static final String OPERATOR = "an-operator-token-for-tests";

    private Http() {}

    public record Answer(int status, HttpResponse<byte[]> response) {
        public JsonNode json() { return JSON.readTree(response.body()); }
        public String header(String n) { return response.headers().firstValue(n).orElse(null); }
    }

    public static Answer get(String url) throws Exception { return send("GET", url, null, null); }

    public static Answer send(String method, String url, Object body, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(15)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body instanceof String s ? s : JSON.writeValueAsString(body)));
        if (token != null) b.header("Authorization", "Bearer " + token);
        HttpResponse<byte[]> r = CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        return new Answer(r.statusCode(), r);
    }
}
