package com.jkbootup.search.root;

import com.jkbootup.search.wire.Wire;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import tools.jackson.databind.ObjectMapper;

/** Sends one message to one leaf. All decisions about copies, waiting and hedging are in {@link Fanout}. */
final class LeafClient implements AutoCloseable {
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(200))
            .executor(Executors.newVirtualThreadPerTaskExecutor()).build();
    private final ObjectMapper json;
    private final String token;

    LeafClient(ObjectMapper json, String token) { this.json = json; this.token = token; }

    <T> CompletableFuture<T> post(Replica leaf, String path, Object body, Class<T> type, long timeoutMs) {
        return send(leaf, HttpRequest.newBuilder(URI.create(leaf.address + path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))), type, timeoutMs);
    }

    <T> CompletableFuture<T> get(Replica leaf, String path, Class<T> type, long timeoutMs) {
        return send(leaf, HttpRequest.newBuilder(URI.create(leaf.address + path)).GET(), type, timeoutMs);
    }

    private <T> CompletableFuture<T> send(Replica leaf, HttpRequest.Builder request, Class<T> type, long timeoutMs) {
        CompletableFuture<HttpResponse<byte[]>> sent = http.sendAsync(request.header(Wire.TOKEN, token).header(Wire.SHARD, Integer.toString(leaf.shard)).timeout(Duration.ofMillis(Math.max(1, timeoutMs))).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        CompletableFuture<T> answer = sent.thenApply(r -> {
            if (r.statusCode() / 100 != 2) throw new java.util.concurrent.CompletionException(new IOException("leaf answered " + r.statusCode()));
            return json.readValue(r.body(), type);
        });
        // Cancelling only the derived future would leave the exchange running on the leaf.
        answer.whenComplete((v, e) -> { if (answer.isCancelled()) sent.cancel(true); });
        return answer;
    }

    @Override public void close() { http.shutdownNow(); }
}
