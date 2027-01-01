package com.jkbootup.objects.node;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * The HTTP face of one {@link VolumeStore}. A node knows shards only: no buckets, no object names, no other nodes. All decisions are taken by the
 * gateway, which keeps this process small enough to run seven of them on one computer.
 *
 * <pre>
 * PUT    /shards/{blob}/{stripe}/{index}[?replace]   X-Crc32c: hex     201 stored, 200 was there
 * GET    /shards/{blob}/{stripe}/{index}             200, 404, 422 (checksum mismatch)      HEAD adds X-Volume and X-Offset
 * DELETE /shards/{blob}/{stripe}/{index}             DELETE /blobs/{blob}
 * GET    /shards?after=&limit=                       names in order, one per line
 * POST   /check                                      body: names; answer: those that are missing or damaged
 * POST   /scrub, /compact                            run now      GET /corrupt, /stats, /health, /metrics
 * </pre>
 */
public final class StorageNode {
    private static final int MAX_SHARD = 4 << 20;
    private static final String[] OPS = {"put", "get", "delete", "check", "other"};

    private final String id;
    private final byte[] token;
    private final VolumeStore store;
    private final HttpServer server;
    private final long scrubRate;
    private final double compactRatio;
    private final ScheduledExecutorService background = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("background").factory());
    /** Bodies held in memory at one time. Without a limit a burst of writes ends the process; with it the burst gets 503 and tries another node. */
    private final Semaphore bodies = new Semaphore(24);
    private final AtomicLongArray count = new AtomicLongArray(OPS.length), nanos = new AtomicLongArray(OPS.length), errors = new AtomicLongArray(OPS.length);
    private volatile VolumeStore.ScrubResult lastScrub = new VolumeStore.ScrubResult(0, 0, 0);

    StorageNode(String id, int port, String token, VolumeStore store, long scrubRate, double compactRatio) throws IOException {
        this.id = id;
        this.token = token.getBytes(StandardCharsets.UTF_8);
        this.store = store;
        this.scrubRate = scrubRate;
        this.compactRatio = compactRatio;
        server = HttpServer.create(new InetSocketAddress(port), 256);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
    }

    int port() { return server.getAddress().getPort(); }

    void start(long scrubEverySeconds, long compactEverySeconds) {
        background.scheduleWithFixedDelay(quietly("scrub", () -> lastScrub = store.scrub(scrubRate)), scrubEverySeconds, scrubEverySeconds, TimeUnit.SECONDS);
        background.scheduleWithFixedDelay(quietly("compaction", () -> {
            for (var c : store.compact(compactRatio)) log("INFO", "compacted volume " + c.volume() + " from " + c.before() + " to " + c.after() + " bytes");
        }), compactEverySeconds, compactEverySeconds, TimeUnit.SECONDS);
        server.start();
    }

    void stop() throws IOException {
        background.shutdownNow();
        server.stop(3);
        store.close();
    }

    private interface Job { void run() throws Exception; }

    private Runnable quietly(String what, Job job) {
        return () -> {
            try {
                job.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {                    // an exception would silently end the schedule
                log("ERROR", what + " failed: " + e);
            }
        };
    }

    // ---------- requests ----------

    private record Answer(int status, byte[] body, String type) {
        static Answer text(int status, String s) { return new Answer(status, s.getBytes(StandardCharsets.UTF_8), "text/plain; charset=utf-8"); }
        static Answer json(int status, String s) { return new Answer(status, s.getBytes(StandardCharsets.UTF_8), "application/json"); }
    }

    private void handle(HttpExchange x) throws IOException {
        long began = System.nanoTime();
        int op = 4;
        Answer a;
        try (x) {
            String path = x.getRequestURI().getPath(), method = x.getRequestMethod();
            if (path.startsWith("/shards/")) op = switch (method) { case "PUT" -> 0; case "GET", "HEAD" -> 1; default -> 2; };
            else if (path.startsWith("/blobs/")) op = 2;
            else if (path.equals("/check")) op = 3;
            try {
                String meant = x.getRequestHeaders().getFirst("X-Node-Name");
                if (meant != null && !meant.equals(id)) a = Answer.text(421, "this is " + id + ", not " + meant);
                else a = path.equals("/health") || path.equals("/metrics") || authorised(x) ? route(x, method, path) : Answer.text(401, "the node token is missing or wrong");
            } catch (VolumeStore.NotFound e) {
                a = Answer.text(404, e.getMessage());
            } catch (VolumeStore.Corrupt e) {
                log("WARN", e.getMessage());
                a = Answer.text(422, e.getMessage());
            } catch (VolumeStore.BadUpload | IllegalArgumentException e) {
                a = Answer.text(400, String.valueOf(e.getMessage()));
            } catch (VolumeStore.Conflict e) {
                a = Answer.text(409, e.getMessage());
            } catch (VolumeStore.Full e) {
                a = Answer.text(507, e.getMessage());
            } catch (VolumeStore.ReadOnly e) {
                a = Answer.text(503, e.getMessage());
            } catch (IOException | InterruptedException e) {
                log("ERROR", method + " " + path + ": " + e);
                a = Answer.text(500, "disk or connection error");
            }
            if (a.status >= 500 || a.status == 422) errors.incrementAndGet(op);
            x.getResponseHeaders().set("Content-Type", a.type);
            boolean head = method.equals("HEAD");
            x.sendResponseHeaders(a.status, head || a.body.length == 0 ? -1 : a.body.length);
            if (!head && a.body.length > 0) x.getResponseBody().write(a.body);
        } finally {
            count.incrementAndGet(op);
            nanos.addAndGet(op, System.nanoTime() - began);
        }
    }

    private boolean authorised(HttpExchange x) {
        String given = x.getRequestHeaders().getFirst("X-Node-Token");
        return given != null && MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), token);
    }

    private Answer route(HttpExchange x, String method, String path) throws IOException, InterruptedException {
        String query = x.getRequestURI().getQuery();
        if (path.startsWith("/shards/")) {
            ShardKey key = ShardKey.parse(path.substring(8));
            return switch (method) {
                case "PUT" -> put(x, key, "replace".equals(query));
                case "GET" -> new Answer(200, store.read(key), "application/octet-stream");
                case "HEAD" -> head(x, key);
                case "DELETE" -> Answer.json(200, "{\"removed\":" + store.delete(List.of(key)) + "}");
                default -> Answer.text(405, "not supported");
            };
        }
        return switch (method + " " + (path.startsWith("/blobs/") ? "/blobs" : path)) {
            case "DELETE /blobs" -> Answer.json(200, "{\"removed\":" + store.deleteBlob(UUID.fromString(path.substring(7))) + "}");
            case "GET /shards" -> {
                String after = param(query, "after");
                int limit = Math.clamp(Integer.parseInt(param(query, "limit") == null ? "1000" : param(query, "limit")), 1, 10_000);
                yield lines(store.keys(after == null ? null : ShardKey.parse(after), limit));
            }
            case "POST /check" -> {
                byte[] body = x.getRequestBody().readNBytes(4 << 20);
                List<ShardKey> bad = new ArrayList<>();
                for (String line : new String(body, StandardCharsets.UTF_8).split("\n")) {
                    if (line.isBlank()) continue;
                    ShardKey k = ShardKey.parse(line.strip());
                    if (store.locate(k) == null || store.isCorrupt(k)) bad.add(k);
                }
                yield lines(bad);
            }
            case "GET /corrupt" -> lines(store.corruptShards());
            case "POST /scrub" -> {
                var r = store.scrub(1L << 40);
                lastScrub = r;
                yield Answer.json(200, "{\"checked\":" + r.checked() + ",\"bytes\":" + r.bytes() + ",\"corrupt\":" + r.corrupt() + "}");
            }
            case "POST /compact" -> {
                String ratio = param(query, "ratio");
                long before = 0, after = 0;
                var done = store.compact(ratio == null ? compactRatio : Double.parseDouble(ratio));
                for (var c : done) { before += c.before(); after += c.after(); }
                yield Answer.json(200, "{\"volumes\":" + done.size() + ",\"before\":" + before + ",\"after\":" + after + "}");
            }
            case "GET /health" -> {
                var s = store.stats();
                yield Answer.json(s.failed() ? 503 : 200, "{\"node\":\"" + id + "\",\"bytes\":" + s.bytes() + ",\"capacity\":" + s.capacity() + "}");
            }
            case "GET /stats" -> Answer.json(200, stats());
            case "GET /metrics" -> new Answer(200, metrics().getBytes(StandardCharsets.UTF_8), "text/plain; version=0.0.4");
            default -> Answer.text(404, "no such resource");
        };
    }

    private Answer put(HttpExchange x, ShardKey key, boolean replace) throws IOException {
        String crc = x.getRequestHeaders().getFirst("X-Crc32c"), length = x.getRequestHeaders().getFirst("Content-Length");
        if (crc == null || length == null) return Answer.text(400, "X-Crc32c and Content-Length are required");
        int n = Integer.parseInt(length);
        if (n < 0 || n > MAX_SHARD) return Answer.text(413, "a shard has at most " + MAX_SHARD + " bytes");
        if (!bodies.tryAcquire()) return Answer.text(503, "too many writes at once");
        try {
            byte[] data = new byte[n];                      // readNBytes(n) would collect pieces first and need twice as much
            if (x.getRequestBody().readNBytes(data, 0, n) != n) return Answer.text(400, "the body is shorter than announced");
            return Answer.text(store.put(key, data, 0, n, Integer.parseUnsignedInt(crc, 16), replace) ? 201 : 200, "");
        } finally {
            bodies.release();
        }
    }

    private Answer head(HttpExchange x, ShardKey key) throws IOException {
        var at = store.locate(key);
        if (at == null) throw new VolumeStore.NotFound(key);
        x.getResponseHeaders().set("X-Volume", at.volume().path.getFileName().toString());
        x.getResponseHeaders().set("X-Offset", Long.toString(at.offset() + RecordHeader.SIZE));
        x.getResponseHeaders().set("X-Length", Integer.toString(at.length()));
        return Answer.text(200, "");
    }

    private static Answer lines(List<ShardKey> keys) {
        StringBuilder b = new StringBuilder();
        for (ShardKey k : keys) b.append(k).append('\n');
        return Answer.text(200, b.toString());
    }

    private static String param(String query, String name) {
        if (query == null) return null;
        for (String p : query.split("&")) if (p.startsWith(name + "=")) return p.substring(name.length() + 1);
        return null;
    }

    private String stats() {
        var s = store.stats();
        return ("{\"node\":\"%s\",\"shards\":%d,\"volumes\":%d,\"bytes\":%d,\"deadBytes\":%d,\"tombstoneBytes\":%d,\"capacity\":%d,\"puts\":%d,\"syncs\":%d,"
                + "\"corrupt\":%d,\"reclaimed\":%d,\"lastScrubChecked\":%d}").formatted(id, s.shards(), s.volumes(), s.bytes(), s.deadBytes(), s.tombstoneBytes(),
                s.capacity(), s.puts(), s.syncs(), s.corrupt(), s.reclaimed(), lastScrub.checked());
    }

    private String metrics() {
        var s = store.stats();
        StringBuilder b = new StringBuilder();
        gauge(b, "node_shards", s.shards());
        gauge(b, "node_volumes", s.volumes());
        gauge(b, "node_volume_bytes", s.bytes());
        gauge(b, "node_dead_bytes", s.deadBytes());
        gauge(b, "node_capacity_bytes", s.capacity());
        gauge(b, "node_corrupt_shards", s.corrupt());
        gauge(b, "node_writes_disabled", s.failed() ? 1 : 0);
        b.append("# TYPE node_fsync_total counter\nnode_fsync_total ").append(s.syncs()).append('\n');
        b.append("# TYPE node_reclaimed_bytes_total counter\nnode_reclaimed_bytes_total ").append(s.reclaimed()).append('\n');
        b.append("# TYPE node_request_seconds summary\n");
        for (int i = 0; i < OPS.length; i++) {
            b.append("node_request_seconds_count{op=\"").append(OPS[i]).append("\"} ").append(count.get(i)).append('\n');
            b.append("node_request_seconds_sum{op=\"").append(OPS[i]).append("\"} ").append(nanos.get(i) / 1e9).append('\n');
        }
        b.append("# TYPE node_request_errors_total counter\n");
        for (int i = 0; i < OPS.length; i++) b.append("node_request_errors_total{op=\"").append(OPS[i]).append("\"} ").append(errors.get(i)).append('\n');
        return b.toString();
    }

    private static void gauge(StringBuilder b, String name, long v) { b.append("# TYPE ").append(name).append(" gauge\n").append(name).append(' ').append(v).append('\n'); }

    private void log(String level, String message) {
        System.out.println("{\"@timestamp\":\"" + Instant.now() + "\",\"level\":\"" + level + "\",\"node\":\"" + id + "\",\"message\":\"" + message.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}");
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    public static void main(String[] args) throws Exception {
        boolean selfCheck = args.length > 0 && args[0].equals("--self-check");
        Path dir = selfCheck ? Files.createTempDirectory("self-check") : Path.of(env("NODE_DATA", "/data"));
        String token = env("NODE_TOKEN", selfCheck ? "self-check" : "");
        if (token.isBlank()) throw new IllegalStateException("NODE_TOKEN must be set");
        var store = new VolumeStore(dir, Long.parseLong(env("NODE_VOLUME_BYTES", "67108864")), Long.parseLong(env("NODE_CAPACITY_BYTES", "2147483648")));
        var node = new StorageNode(env("NODE_ID", "node"), selfCheck ? 0 : Integer.parseInt(env("NODE_PORT", "9000")), token, store,
                Long.parseLong(env("NODE_SCRUB_BYTES_PER_SECOND", "8388608")), Double.parseDouble(env("NODE_COMPACT_RATIO", "0.5")));
        node.start(Long.parseLong(env("NODE_SCRUB_EVERY_SECONDS", "300")), Long.parseLong(env("NODE_COMPACT_EVERY_SECONDS", "30")));
        node.log("INFO", "listening on port " + node.port() + " with " + store.stats().shards() + " shards");
        if (selfCheck) {                       // used while the image is built: touches the main classes, then ends
            var key = new ShardKey(UUID.randomUUID(), 0, 0);
            store.put(key, new byte[] {1}, 0, 1, RecordHeader.crc(new byte[] {1}, 0, 1), false);
            store.read(key);
            node.stop();
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try { node.stop(); } catch (IOException e) { node.log("ERROR", "shutdown: " + e); }
        }));
    }
}
