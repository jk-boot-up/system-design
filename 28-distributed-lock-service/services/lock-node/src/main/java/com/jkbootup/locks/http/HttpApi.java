package com.jkbootup.locks.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jkbootup.locks.core.LockServer;
import com.jkbootup.locks.core.Reply;
import com.jkbootup.locks.node.EventHub;
import com.jkbootup.locks.node.LockNode;
import com.jkbootup.locks.node.Log;
import com.jkbootup.locks.node.Metrics;
import com.jkbootup.locks.node.NodeConfig;
import com.jkbootup.locks.table.Command;
import com.jkbootup.locks.table.LockEvent;
import com.jkbootup.locks.table.LockTable;
import com.jkbootup.locks.table.Result;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

/** The HTTP interface. Each request has its own virtual thread, which waits for the answer of the one thread that owns the lock table. */
public final class HttpApi implements AutoCloseable {
    static final int MIN_TTL_MS = 2_000;
    static final int MAX_TTL_MS = 60_000;
    static final int MAX_WAIT_MS = 60_000;
    private static final int MAX_BODY = 16 << 10;
    private static final Pattern SESSION = Pattern.compile("[A-Za-z0-9-]{16,64}");
    private static final Pattern LOCK = Pattern.compile("[A-Za-z0-9._:-]+(/[A-Za-z0-9._:-]+)*");
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final LockNode node;
    private final NodeConfig config;
    private final Metrics metrics;
    private final EventHub events;
    private final Access access;
    private final HttpServer server;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean closing;

    public HttpApi(LockNode node, NodeConfig config, Metrics metrics, EventHub events) throws IOException {
        this.node = node;
        this.config = config;
        this.metrics = metrics;
        this.events = events;
        this.access = new Access(config.clientTokens());
        server = HttpServer.create(new InetSocketAddress(config.httpPort()), 1024);
        server.setExecutor(threads);
        server.createContext("/", this::handle);
    }

    public void start() {
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        closing = true;
        server.stop(2);
        threads.shutdownNow();
    }

    // ---------------------------------------------------------------- routing

    private void handle(HttpExchange x) {
        long start = System.nanoTime();
        String operation = "other";
        String outcome = "ok";
        try (x) {
            String method = x.getRequestMethod();
            String path = x.getRequestURI().getPath();
            try {
                if (method.equals("GET") && open(x, path)) return;
                Access.Client client = access.client(x.getRequestHeaders().getFirst("Authorization"));
                if (client == null) throw new Problem(401, "unauthorized", "Send a known token as Authorization: Bearer.");
                if (path.startsWith("/v1/sessions/")) {
                    operation = session(x, method, path.substring(13), client);
                } else if (path.equals("/v1/locks") && method.equals("GET")) {
                    operation = "list";
                    list(x, client);
                } else if (path.startsWith("/v1/locks/")) {
                    operation = lock(x, method, path.substring(10), client);
                } else if (path.equals("/v1/watch") && method.equals("GET")) {
                    operation = "watch";
                    watch(x, client);
                } else {
                    throw new Problem(404, "not-found", "There is nothing at " + path + ".");
                }
            } catch (Problem p) {
                outcome = p.code;
                send(x, p.status, "application/problem+json", p.body());
            } catch (IOException e) {
                outcome = "client-gone";
            } catch (RuntimeException e) {
                outcome = "internal";
                Log.error("request failed", "path", path, "cause", e);
                send(x, 500, "application/problem+json", new Problem(500, "internal", "The node failed to answer.").body());
            }
        } catch (IOException e) {
            outcome = "client-gone";
        } finally {
            if (!operation.equals("other")) {
                metrics.count("locks_requests_total{operation=\"" + operation + "\",result=\"" + outcome + "\"}");
                if (!operation.equals("watch") && !operation.equals("acquire_wait")) metrics.time("locks_" + operation + "_seconds", System.nanoTime() - start);
            }
        }
    }

    /** What needs no token: health, metrics, the state of the cluster and the page that shows it. */
    private boolean open(HttpExchange x, String path) throws IOException {
        switch (path) {
            case "/health/live" -> send(x, 200, "application/json", Map.of("status", "up"));
            case "/health/ready" -> {
                boolean ready = !closing && Boolean.TRUE.equals(node.status().get("ready"));
                send(x, ready ? 200 : 503, "application/json", Map.of("status", ready ? "up" : "no leader"));
            }
            case "/metrics" -> sendBytes(x, 200, "text/plain; version=0.0.4", metrics.text().getBytes(StandardCharsets.UTF_8));
            case "/v1/status" -> {
                x.getResponseHeaders().set("Access-Control-Allow-Origin", "*");         // read-only, so that one page can show all nodes
                send(x, 200, "application/json", node.status());
            }
            case "/" -> {
                try (InputStream page = HttpApi.class.getResourceAsStream("/cluster.html")) {
                    sendBytes(x, 200, "text/html; charset=utf-8", page.readAllBytes());
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- sessions

    private String session(HttpExchange x, String method, String rest, Access.Client client) throws IOException {
        boolean keepAlive = rest.endsWith("/keepalive");
        String id = keepAlive ? rest.substring(0, rest.length() - 10) : rest;
        // The client chooses the id. That makes opening a session repeatable, and an unguessable id is what stops others from using it.
        if (!SESSION.matcher(id).matches()) throw new Problem(400, "bad-session-id", "A session id has 16 to 64 letters, digits or dashes.");
        if (keepAlive && method.equals("POST")) {
            check(done(ask((s, f) -> s.keepAlive(node.time(), id, client.name(), f::complete), 5_000)));
            send(x, 200, "application/json", Map.of("session", id));
            return "keepalive";
        }
        if (!keepAlive && method.equals("PUT")) {
            JsonNode b = body(x);
            String owner = text(b, "owner", 100);
            int ttl = (int) number(b, "ttlMs", MIN_TTL_MS, MAX_TTL_MS);
            Result r = check(done(ask((s, f) -> s.submit(node.time(), new Command.OpenSession(id, client.name(), owner, ttl), f::complete), 5_000)));
            send(x, r.status() == Result.Status.OK ? 201 : 200, "application/json", Map.of("session", id, "owner", owner, "ttlMs", ttl));
            return "open";
        }
        if (!keepAlive && method.equals("DELETE")) {
            check(done(ask((s, f) -> s.submit(node.time(), new Command.CloseSession(id, client.name()), f::complete), 5_000)));
            x.getRequestBody().readNBytes(MAX_BODY);
            x.sendResponseHeaders(204, -1);
            x.getResponseBody().close();                    // otherwise the server closes the whole connection
            return "close";
        }
        throw new Problem(405, "method-not-allowed", method + " is not possible here.");
    }

    // ---------------------------------------------------------------- locks

    private String lock(HttpExchange x, String method, String rest, Access.Client client) throws IOException {
        if (method.equals("GET")) {
            String name = lockName(rest, client);
            boolean local = "local".equals(query(x).get("consistency"));
            Object found = local ? localRead(t -> view(t, name)) : value(ask((s, f) -> s.read(node.time(), t -> view(t, name), f::complete), 5_000));
            send(x, 200, "application/json", found);
            return local ? "read_local" : "read";
        }
        if (!method.equals("POST")) throw new Problem(405, "method-not-allowed", method + " is not possible here.");
        int slash = rest.lastIndexOf('/');
        String verb = rest.substring(slash + 1);
        String name = lockName(slash < 0 ? "" : rest.substring(0, slash), client);
        JsonNode b = body(x);
        String session = text(b, "session", 64);
        if (verb.equals("acquire")) {
            long request = number(b, "request", 1, Long.MAX_VALUE);
            long wait = b.has("waitMs") ? number(b, "waitMs", 0, MAX_WAIT_MS) : 0;
            long start = System.nanoTime();
            Result r = check(done(ask((s, f) -> s.acquire(node.time(), session, client.name(), request, name, wait, f::complete), wait + 5_000)));
            Map<String, Object> answer = new LinkedHashMap<>();
            answer.put("lock", name);
            answer.put("token", r.token());
            answer.put("waitedMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            send(x, 200, "application/json", answer);
            return wait > 0 ? "acquire_wait" : "acquire";
        }
        if (verb.equals("release")) {
            long token = number(b, "token", 1, Long.MAX_VALUE);
            Result r = check(done(ask((s, f) -> s.submit(node.time(), new Command.Release(session, client.name(), name, token), f::complete), 5_000)));
            // Not being the holder any more is a normal answer to a repeated release, not an error.
            send(x, 200, "application/json", Map.of("lock", name, "released", r.status() == Result.Status.RELEASED));
            return "release";
        }
        throw new Problem(404, "not-found", "A lock can be acquired or released, not '" + verb + "'.");
    }

    private void list(HttpExchange x, Access.Client client) throws IOException {
        String prefix = query(x).getOrDefault("prefix", "");
        String allowed = client.prefix().equals("*") || prefix.startsWith(client.prefix()) ? prefix : client.prefix();
        Object found = value(ask((s, f) -> s.read(node.time(), t -> t.locks(allowed, 200).stream().map(HttpApi::describe).toList(), f::complete), 5_000));
        send(x, 200, "application/json", Map.of("locks", found));
    }

    private Object localRead(java.util.function.Function<LockTable, Object> query) {
        CompletableFuture<Object> f = node.ask((LockServer s, CompletableFuture<Object> a) -> a.complete(query.apply(s.table())));
        return join(f, 5_000);
    }

    private Map<String, Object> view(LockTable t, String name) {
        LockTable.LockView v = t.lock(name);
        if (v != null) return describe(v);
        Map<String, Object> free = new LinkedHashMap<>();
        free.put("lock", name);
        free.put("held", false);
        return free;
    }

    /** The session id is left out: who knows it can act for the holder. */
    private static Map<String, Object> describe(LockTable.LockView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lock", v.name());
        m.put("held", true);
        m.put("owner", v.owner());
        m.put("token", v.token());
        m.put("waiting", v.waiters());
        return m;
    }

    /** Server-sent events. A comment every few seconds finds out whether anybody is still listening. */
    private void watch(HttpExchange x, Access.Client client) throws IOException {
        Map<String, String> q = query(x);
        String prefix = q.getOrDefault("prefix", "");
        if (!client.mayUse(prefix)) throw new Problem(403, "forbidden", "This token may not watch '" + prefix + "'.");
        String resume = x.getRequestHeaders().getFirst("Last-Event-ID");
        if (resume == null) resume = q.get("after");
        long after;
        try {
            after = resume == null ? events.last() : Long.parseLong(resume);
        } catch (NumberFormatException e) {
            throw new Problem(400, "bad-request", "'after' must be the number of an event.");
        }
        x.getResponseHeaders().set("Content-Type", "text/event-stream");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(200, 0);
        OutputStream out = x.getResponseBody();
        out.write((": after " + after + "\n\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        try {
            while (!closing) {
                EventHub.Batch batch = events.after(after, 5_000);
                StringBuilder text = new StringBuilder();
                if (batch.gap()) text.append("event: gap\ndata: {\"readAgain\":true}\n\n");
                for (LockEvent e : batch.events()) {
                    if (!e.lock().startsWith(prefix)) continue;
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("type", e.type().name().toLowerCase());
                    d.put("lock", e.lock());
                    d.put("owner", e.owner());
                    d.put("token", e.token());
                    text.append("id: ").append(e.number()).append("\ndata: ").append(JSON.writeValueAsString(d)).append("\n\n");
                }
                if (text.isEmpty()) text.append(": still here\n\n");
                out.write(text.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
                after = batch.last();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------------------------------------------------------- answers

    private Reply ask(BiConsumer<LockServer, CompletableFuture<Reply>> action, long timeoutMs) {
        return join(node.ask(action), timeoutMs);
    }

    private static <T> T join(CompletableFuture<T> f, long timeoutMs) {
        try {
            return f.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | InterruptedException e) {
            throw unknown();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    private Reply known(Reply reply) {
        if (reply instanceof Reply.NotLeader(int leader)) {
            Problem p = new Problem(421, "not-leader", leader == 0 ? "There is no leader at the moment. Try again shortly." : "Ask node " + leader + ".");
            if (leader != 0) {
                p.with("leader", leader);
                if (config.publicUrls().containsKey(leader)) p.with("leaderUrl", config.publicUrls().get(leader));
            }
            throw p;
        }
        if (reply instanceof Reply.Unknown) throw unknown();
        return reply;
    }

    private static Problem unknown() {
        return new Problem(503, "outcome-unknown", "The leader changed or did not answer in time. Repeat the same request; it is not carried out twice.");
    }

    private Result done(Reply reply) {
        return ((Reply.Done) known(reply)).result();
    }

    private Object value(Reply reply) {
        return ((Reply.Value) known(reply)).value();
    }

    private static Result check(Result r) {
        return switch (r.status()) {
            case NO_SESSION -> throw new Problem(410, "session-gone", "The session does not exist or its lease has ended. Its locks are released.");
            case FORBIDDEN -> throw new Problem(403, "forbidden", "The session belongs to another client.");
            case BUSY -> throw new Problem(409, "lock-busy", "The lock is held by " + r.holder() + ".").with("owner", r.holder()).with("waiting", r.ahead());
            case WAIT_ENDED -> throw new Problem(409, "wait-timed-out", "The lock did not become free in time.");
            case OLD_REQUEST -> throw new Problem(409, "old-request", "A newer request of this session was seen. This one changed nothing; use a new number.");
            case ALREADY_HELD -> throw new Problem(409, "already-held", "This session holds the lock or waits for it. Locks are not re-entrant.");
            case LIMIT -> throw new Problem(429, "limit-reached", "A limit on sessions, locks per session or waiters is reached.");
            default -> r;
        };
    }

    private String lockName(String name, Access.Client client) {
        if (name.length() > 200 || !LOCK.matcher(name).matches()) {
            throw new Problem(400, "bad-lock-name", "A lock name has up to 200 letters, digits and . _ : - in parts separated by single slashes.");
        }
        if (!client.mayUse(name)) throw new Problem(403, "forbidden", "This token may use only locks that start with '" + client.prefix() + "'.");
        return name;
    }

    private static JsonNode body(HttpExchange x) throws IOException {
        byte[] bytes = x.getRequestBody().readNBytes(MAX_BODY + 1);
        if (bytes.length > MAX_BODY) throw new Problem(413, "too-large", "The body is larger than " + MAX_BODY + " bytes.");
        try {
            JsonNode n = JSON.readTree(bytes);
            if (n != null && n.isObject()) return n;
        } catch (JsonProcessingException e) {
            // answered below
        }
        throw new Problem(400, "bad-request", "The body must be a JSON object.");
    }

    private static String text(JsonNode b, String name, int max) {
        JsonNode v = b.get(name);
        if (v == null || !v.isTextual() || v.textValue().isBlank() || v.textValue().length() > max) {
            throw new Problem(400, "bad-request", "'" + name + "' must be a text of 1 to " + max + " characters.");
        }
        return v.textValue();
    }

    private static long number(JsonNode b, String name, long min, long max) {
        JsonNode v = b.get(name);
        if (v == null || !v.canConvertToLong() || !v.isIntegralNumber() || v.longValue() < min || v.longValue() > max) {
            throw new Problem(400, "bad-request", "'" + name + "' must be a whole number from " + min + " to " + max + ".");
        }
        return v.longValue();
    }

    private static Map<String, String> query(HttpExchange x) {
        Map<String, String> q = new HashMap<>();
        String raw = x.getRequestURI().getRawQuery();
        if (raw == null) return q;
        for (String p : List.of(raw.split("&"))) {
            int eq = p.indexOf('=');
            if (eq > 0) q.put(p.substring(0, eq), URLDecoder.decode(p.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return q;
    }

    private static void send(HttpExchange x, int status, String type, Object body) throws IOException {
        sendBytes(x, status, type, JSON.writeValueAsBytes(body));
    }

    private static void sendBytes(HttpExchange x, int status, String type, byte[] bytes) throws IOException {
        x.getRequestBody().readNBytes(MAX_BODY);          // an unread body would make the server close the connection
        x.getResponseHeaders().set("Content-Type", type);
        x.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        x.getResponseBody().write(bytes);
    }
}
