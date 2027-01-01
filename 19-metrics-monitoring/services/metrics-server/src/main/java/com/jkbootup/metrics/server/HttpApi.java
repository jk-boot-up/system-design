package com.jkbootup.metrics.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.query.Durations;
import com.jkbootup.metrics.query.Engine;
import com.jkbootup.metrics.query.QueryException;
import com.jkbootup.metrics.query.Row;
import com.jkbootup.metrics.query.Value;
import com.jkbootup.metrics.rules.AlertRule;
import com.jkbootup.metrics.rules.RuleEngine;
import com.jkbootup.metrics.scrape.ExpositionParser;
import com.jkbootup.metrics.scrape.Scraper;
import com.jkbootup.metrics.storage.Block;
import com.jkbootup.metrics.storage.Head;
import com.jkbootup.metrics.storage.Tsdb;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * The HTTP interface, on the server that is part of the JDK with one virtual thread per request. The answers to queries have the shape
 * of the Prometheus API, so Grafana can use this server as a data source. Errors are problem details (RFC 9457).
 */
public final class HttpApi implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_PUSH = 8 << 20;
    private static final int PARALLEL_QUERIES = 4;

    private record Problem(int status, String title, String detail) {
    }

    private static final class HttpError extends RuntimeException {
        final Problem problem;

        HttpError(int status, String title, String detail) {
            super(detail);
            problem = new Problem(status, title, detail);
        }
    }

    private interface Handler {
        void handle(HttpExchange x) throws Exception;
    }

    private final Tsdb db;
    private final Engine engine;
    private final Scraper scraper;
    private final RuleEngine rules;
    private final SelfMetrics metrics;
    private final Clock clock;
    private final String token;
    private final BooleanSupplier ready;
    private final HttpServer server;
    /** Queries are the only requests that can use much memory and processor time; a few at once keeps room for scrapes and rules. */
    private final Semaphore queries = new Semaphore(PARALLEL_QUERIES, true);

    public HttpApi(int port, Tsdb db, Engine engine, Scraper scraper, RuleEngine rules, SelfMetrics metrics, Clock clock, String token,
                   BooleanSupplier ready) throws IOException {
        this.db = db;
        this.engine = engine;
        this.scraper = scraper;
        this.rules = rules;
        this.metrics = metrics;
        this.clock = clock;
        this.token = token;
        this.ready = ready;
        server = HttpServer.create(new InetSocketAddress(port), 256);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        route("GET", "/", this::page);
        route("GET", "/metrics", x -> send(x, 200, "text/plain; version=0.0.4", metrics.text().getBytes(StandardCharsets.UTF_8)));
        route("GET", "/health/live", x -> json(x, 200, Map.of("status", "up")));
        route("GET", "/health/ready", x -> json(x, ready.getAsBoolean() ? 200 : 503, Map.of("status", ready.getAsBoolean() ? "ready" : "stopping")));
        route("GET", "/api/v1/query", x -> query(x, false));
        route("GET", "/api/v1/query_range", x -> query(x, true));
        route("GET", "/api/v1/labels", x -> success(x, db.labelNames()));
        route("GET", "/api/v1/label", this::labelValues);
        route("GET", "/api/v1/targets", x -> success(x, scraper == null ? List.of() : scraper.status()));
        route("GET", "/api/v1/rules", this::rules);
        route("GET", "/api/v1/alerts", x -> success(x, rules == null ? List.of() : rules.alerts().stream().map(HttpApi::alert).toList()));
        route("GET", "/api/v1/status/store", this::store);
        route("GET", "/api/v1/status/cardinality", this::cardinality);
        route("POST", "/api/v1/push", this::push);
    }

    public HttpApi start() {
        server.start();
        return this;
    }

    public int port() {
        return server.getAddress().getPort();
    }

    private void route(String method, String path, Handler h) {
        server.createContext(path, x -> {
            try (x) {
                try {
                    String asked = x.getRequestURI().getPath();
                    boolean exact = asked.equals(path) || path.equals("/api/v1/label") && asked.startsWith("/api/v1/label/");
                    if (!exact) throw new HttpError(404, "Not found", "there is nothing at " + asked);
                    if (!x.getRequestMethod().equals(method)) {
                        x.getResponseHeaders().set("Allow", method);
                        throw new HttpError(405, "Method not allowed", "use " + method);
                    }
                    if (asked.startsWith("/api/")) authorize(x);
                    h.handle(x);
                } catch (HttpError e) {
                    problem(x, e.problem);
                } catch (QueryException | ExpositionParser.BadExposition | IllegalArgumentException e) {
                    problem(x, new Problem(400, "Bad request", e.getMessage()));
                } catch (Tsdb.TooManySamplesException e) {
                    problem(x, new Problem(422, "Query too large", e.getMessage()));
                } catch (Block.CorruptBlockException e) {
                    Log.error("corrupt_block", "detail", e.getMessage());
                    metrics.count("corrupt_reads_total");
                    problem(x, new Problem(500, "Damaged block", e.getMessage() + "; ask the other replica"));
                } catch (Exception e) {
                    Log.error("request_failed", "path", x.getRequestURI().getPath(), "error", e);
                    problem(x, new Problem(500, "Internal error", "the request failed; the log has the details"));
                }
            }
        });
    }

    /** With no token configured the API is open, which is only right behind a network policy; see design/12-security-design.md. */
    private void authorize(HttpExchange x) {
        if (token == null || token.isBlank()) return;
        String sent = x.getRequestHeaders().getFirst("Authorization");
        byte[] want = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
        if (sent != null && MessageDigest.isEqual(want, sent.getBytes(StandardCharsets.UTF_8))) return;   // takes equally long for every wrong token
        x.getResponseHeaders().set("WWW-Authenticate", "Bearer");
        throw new HttpError(401, "Unauthorized", "send the API token in the Authorization header");
    }

    private void query(HttpExchange x, boolean range) throws Exception {
        Map<String, String> p = params(x);
        String q = need(p, "query");
        if (!queries.tryAcquire(2, TimeUnit.SECONDS)) {
            metrics.count("queries_total{result=\"rejected\"}");
            x.getResponseHeaders().set("Retry-After", "2");
            throw new HttpError(503, "Busy", PARALLEL_QUERIES + " queries are running already");
        }
        long start = System.nanoTime();
        String result = "error";
        try {
            Engine.Result r = range ? engine.range(q, time(need(p, "start")), time(need(p, "end")), step(need(p, "step")))
                    : engine.instant(q, p.containsKey("time") ? time(p.get("time")) : clock.millis());
            success(x, range ? matrix(r) : instant(r));
            result = "ok";
        } finally {
            queries.release();
            metrics.count("queries_total{result=\"" + result + "\"}");
            metrics.observeMs("query_duration_seconds", (System.nanoTime() - start) / 1e6);
        }
    }

    /** Seconds since 1970, with a fraction. */
    private static long time(String s) {
        try {
            return Math.round(Double.parseDouble(s) * 1000);
        } catch (NumberFormatException e) {
            throw new QueryException("not a time in seconds: " + s);
        }
    }

    private static long step(String s) {
        return s.matches("\\d+(\\.\\d+)?") ? Math.round(Double.parseDouble(s) * 1000) : Durations.millis(s);
    }

    private static ObjectNode instant(Engine.Result r) {
        ObjectNode data = JSON.createObjectNode();
        if (r.value() instanceof Value.Scalar s) {
            data.put("resultType", "scalar");
            point(data.putArray("result"), r.times()[0], s.values()[0]);
            return data;
        }
        data.put("resultType", "vector");
        ArrayNode out = data.putArray("result");
        for (Row row : ((Value.Vector) r.value()).rows()) {
            ObjectNode o = out.addObject();
            o.set("metric", JSON.valueToTree(row.labels().toMap()));
            point(o.putArray("value"), r.times()[0], row.values()[0]);
        }
        return data;
    }

    private static ObjectNode matrix(Engine.Result r) {
        ObjectNode data = JSON.createObjectNode().put("resultType", "matrix");
        ArrayNode out = data.putArray("result");
        List<Row> rows;
        if (r.value() instanceof Value.Vector v) rows = v.rows();
        else {
            java.util.BitSet all = new java.util.BitSet();
            all.set(0, r.times().length);
            rows = List.of(new Row(Labels.EMPTY, ((Value.Scalar) r.value()).values(), all));
        }
        for (Row row : rows) {
            ObjectNode o = out.addObject();
            o.set("metric", JSON.valueToTree(row.labels().toMap()));
            ArrayNode values = o.putArray("values");
            row.has().stream().forEach(i -> point(values.addArray(), r.times()[i], row.values()[i]));
        }
        return data;
    }

    /** Values are texts because JSON has no NaN and no infinity. */
    private static void point(ArrayNode into, long time, double v) {
        into.add(time / 1000.0);
        into.add(v == Double.POSITIVE_INFINITY ? "+Inf" : v == Double.NEGATIVE_INFINITY ? "-Inf" : v == Math.rint(v) && Math.abs(v) < 1e15 ? String.valueOf((long) v) : String.valueOf(v));
    }

    private void labelValues(HttpExchange x) throws IOException {
        String[] parts = x.getRequestURI().getPath().split("/");
        if (parts.length != 6 || !parts[5].equals("values")) throw new HttpError(404, "Not found", "use /api/v1/label/<name>/values");
        success(x, db.labelValues(parts[4]));
    }

    private void rules(HttpExchange x) throws IOException {
        ObjectNode out = JSON.createObjectNode();
        ArrayNode rec = out.putArray("recording"), al = out.putArray("alerting");
        if (rules != null) {
            Map<String, String> errors = rules.errors();
            for (RuleEngine.Recording r : rules.recordings()) rec.addObject().put("name", r.name()).put("expr", r.expression).put("error", errors.getOrDefault(r.name(), ""));
            for (AlertRule r : rules.alertRules())
                al.addObject().put("name", r.name).put("expr", r.expression).put("error", errors.getOrDefault(r.name, "")).put("active", r.alerts().size());
        }
        success(x, out);
    }

    private static Map<String, Object> alert(com.jkbootup.metrics.rules.Alert a) {
        Map<String, Object> m = new TreeMap<>();
        m.put("labels", a.labels().toMap());
        m.put("annotations", a.annotations());
        m.put("state", a.state().name().toLowerCase(java.util.Locale.ROOT));
        m.put("activeSince", a.activeSince());
        m.put("value", String.valueOf(a.value()));
        return m;
    }

    private void store(HttpExchange x) throws IOException {
        ObjectNode o = JSON.createObjectNode();
        Head h = db.head();
        o.putObject("head").put("series", h.seriesCount()).put("minTime", h.minTime()).put("maxTime", h.maxTime()).put("chunkBytes", h.chunkBytes());
        o.put("walBytes", db.walBytes());
        ArrayNode blocks = o.putArray("blocks");
        for (Block b : db.blocks()) {
            var m = b.meta();
            blocks.addObject().put("name", m.name()).put("minTime", m.minTime()).put("maxTime", m.maxTime()).put("resolutionMs", m.resolution())
                    .put("series", m.series()).put("chunks", m.chunks()).put("samples", m.samples()).put("bytes", b.bytes());
        }
        success(x, o);
    }

    /** Where the series come from. The answer to "why did the store double overnight" is nearly always at the top of one of these lists. */
    private void cardinality(HttpExchange x) throws IOException {
        Head h = db.head();
        ObjectNode o = JSON.createObjectNode().put("series", h.seriesCount());
        o.set("seriesByMetric", top(h.seriesBy(Labels.NAME)));
        Map<String, Integer> values = new HashMap<>();
        for (String name : h.index().labelNames()) values.put(name, h.index().labelValues(name).size());
        o.set("valuesByLabel", top(values));
        success(x, o);
    }

    private static ArrayNode top(Map<String, Integer> counts) {
        ArrayNode out = JSON.createArrayNode();
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(10)
                .forEach(e -> out.addObject().put("name", e.getKey()).put("count", e.getValue()));
        return out;
    }

    /**
     * For jobs that are gone before a scrape could find them. Each line may carry its own time; sending the same body again changes
     * nothing, so the sender may retry after a timeout. Without times a retry would count as new samples, so then it needs {@code time}.
     */
    private void push(HttpExchange x) throws IOException {
        Map<String, String> p = params(x);
        String job = need(p, "job"), instance = need(p, "instance");
        byte[] body;
        try (InputStream in = x.getRequestBody()) {
            body = in.readNBytes(MAX_PUSH + 1);
        }
        if (body.length > MAX_PUSH) throw new HttpError(413, "Too large", "a push may hold at most " + MAX_PUSH + " bytes");
        long time = p.containsKey("time") ? time(p.get("time")) : Long.MIN_VALUE;
        Head.Batch batch = new Head.Batch();
        ExpositionParser.parse(new String(body, StandardCharsets.UTF_8), (series, value, own) -> {
            long t = own != Long.MIN_VALUE ? own : time;
            if (t == Long.MIN_VALUE) throw new IllegalArgumentException("give every line a timestamp or add ?time=<seconds>, so that a retry is recognised");
            TreeMap<String, String> l = ExpositionParser.labels(series);
            l.put("job", job);
            l.put("instance", instance);
            batch.add(Labels.of(l), t, value);
        });
        db.append(batch);
        ObjectNode o = JSON.createObjectNode();
        for (Head.Outcome r : Head.Outcome.values()) o.put(r.name().toLowerCase(java.util.Locale.ROOT), batch.count(r));
        success(x, o);
    }

    private void page(HttpExchange x) throws IOException {
        try (InputStream in = HttpApi.class.getResourceAsStream("/dashboard.html")) {
            x.getResponseHeaders().set("Content-Security-Policy", "default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'");
            send(x, 200, "text/html; charset=utf-8", in.readAllBytes());
        }
    }

    private static Map<String, String> params(HttpExchange x) {
        Map<String, String> out = new HashMap<>();
        String raw = x.getRequestURI().getRawQuery();
        if (raw != null) for (String kv : raw.split("&")) {
            int eq = kv.indexOf('=');
            if (eq > 0) out.put(kv.substring(0, eq), URLDecoder.decode(kv.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    private static String need(Map<String, String> p, String name) {
        String v = p.get(name);
        if (v == null || v.isBlank()) throw new HttpError(400, "Bad request", "the parameter '" + name + "' is missing");
        return v;
    }

    private static void success(HttpExchange x, Object data) throws IOException {
        ObjectNode o = JSON.createObjectNode().put("status", "success");
        o.set("data", JSON.valueToTree(data));
        json(x, 200, o);
    }

    private static void json(HttpExchange x, int status, Object body) throws IOException {
        send(x, status, "application/json", JSON.writeValueAsBytes(body));
    }

    private static void problem(HttpExchange x, Problem p) throws IOException {
        ObjectNode o = JSON.createObjectNode().put("type", "about:blank").put("title", p.title).put("status", p.status).put("detail", p.detail);
        send(x, p.status, "application/problem+json", JSON.writeValueAsBytes(o));
    }

    private static void send(HttpExchange x, int status, String type, byte[] body) throws IOException {
        x.getResponseHeaders().set("Content-Type", type);
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream o = x.getResponseBody()) {
            o.write(body);
        }
    }

    /** Lets running requests finish for up to two seconds. */
    @Override
    public void close() {
        server.stop(2);
    }
}
