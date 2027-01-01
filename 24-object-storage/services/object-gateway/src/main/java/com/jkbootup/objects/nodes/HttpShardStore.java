package com.jkbootup.objects.nodes;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** The storage nodes over HTTP/1.1 with kept connections. */
public final class HttpShardStore implements ShardStore {
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(500)).build();
    private final String token;
    private final Duration timeout;

    public HttpShardStore(String token, Duration timeout) {
        if (token == null || token.isBlank()) throw new IllegalStateException("OBJECTS_NODE_TOKEN must be set");
        this.token = token;
        this.timeout = timeout;
    }

    @Override
    public void put(StorageNodeRef node, ShardId id, byte[] data, int offset, int length, int crc, boolean replace) throws IOException {
        call(request(node, "/shards/" + id + (replace ? "?replace" : ""), timeout).header("X-Crc32c", Integer.toHexString(crc))
                .PUT(BodyPublishers.ofByteArray(data, offset, length)).build());
    }

    @Override
    public byte[] get(StorageNodeRef node, ShardId id) throws IOException { return call(request(node, "/shards/" + id, timeout).build()); }

    @Override
    public void delete(StorageNodeRef node, ShardId id) throws IOException { call(request(node, "/shards/" + id, timeout).DELETE().build()); }

    @Override
    public void deleteBlob(StorageNodeRef node, UUID blob) throws IOException { call(request(node, "/blobs/" + blob, timeout).DELETE().build()); }

    @Override
    public List<ShardId> check(StorageNodeRef node, List<ShardId> ids) throws IOException {
        String body = ids.stream().map(ShardId::toString).collect(Collectors.joining("\n"));
        return ids(call(request(node, "/check", timeout).POST(BodyPublishers.ofString(body)).build()));
    }

    @Override
    public List<ShardId> list(StorageNodeRef node, ShardId after, int limit) throws IOException {
        return ids(call(request(node, "/shards?limit=" + limit + (after == null ? "" : "&after=" + after), timeout).build()));
    }

    @Override
    public List<ShardId> corrupt(StorageNodeRef node) throws IOException { return ids(call(request(node, "/corrupt", timeout).build())); }

    @Override
    public Health health(StorageNodeRef node) throws IOException {
        String s = new String(call(request(node, "/health", Duration.ofSeconds(1)).build()), StandardCharsets.UTF_8);
        return new Health(number(s, "bytes"), number(s, "capacity"));
    }

    @Override
    public String run(StorageNodeRef node, String job) throws IOException {
        return new String(call(request(node, "/" + job, Duration.ofMinutes(5)).POST(BodyPublishers.noBody()).build()), StandardCharsets.UTF_8);
    }

    private HttpRequest.Builder request(StorageNodeRef node, String path, Duration limit) {
        URI uri = URI.create(node.url() + path);
        // An address can pass to another node after a restart while the old name is still cached. So every call says whom it means, and the wrong node refuses.
        return HttpRequest.newBuilder(uri).timeout(limit).header("X-Node-Token", token).header("X-Node-Name", uri.getHost().split("\\.")[0]);
    }

    private byte[] call(HttpRequest r) throws IOException {
        HttpResponse<byte[]> a;
        try {
            a = http.send(r, BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
        if (a.statusCode() < 300) return a.body();
        String m = r.uri() + " answered " + a.statusCode() + " " + new String(a.body(), StandardCharsets.UTF_8);
        if (a.statusCode() == 404 || a.statusCode() == 422) throw new ShardGone(m, a.statusCode() == 422);
        throw new IOException(m);
    }

    private static List<ShardId> ids(byte[] body) { return new String(body, StandardCharsets.UTF_8).lines().filter(l -> !l.isBlank()).map(ShardId::parse).toList(); }

    private static long number(String json, String name) {
        int at = json.indexOf("\"" + name + "\":") + name.length() + 3, end = at;
        while (end < json.length() && Character.isDigit(json.charAt(end))) end++;
        return Long.parseLong(json.substring(at, end));
    }
}
