package com.jkbootup.metrics.router;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

/** The process around {@link Router}: HTTP in, webhooks out, state on disk. */
public final class Main implements AutoCloseable {
    private static final ObjectMapper JSON = StateFile.JSON;
    private static final int MAX_BODY = 4 << 20;

    private final Settings settings;
    private final Clock clock;
    private final Router router;
    private final StateFile file;
    private final HttpServer server;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final LongAdder sent = new LongAdder(), failures = new LongAdder();

    public Main(Settings settings, Path stateFile, int port, Clock clock) throws IOException {
        this.settings = settings;
        this.clock = clock;
        this.file = new StateFile(stateFile);
        this.router = new Router(settings, file.load());
        server = HttpServer.create(new InetSocketAddress(port), 128);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", x -> {
            try (x) {
                try {
                    handle(x);
                } catch (IllegalArgumentException | com.fasterxml.jackson.core.JacksonException | java.time.DateTimeException e) {
                    problem(x, 400, "Bad request", String.valueOf(e.getMessage()));
                } catch (Exception e) {
                    log("error", "request_failed", "error", e);
                    problem(x, 500, "Internal error", "the request failed; the log has the details");
                }
            }
        });
        server.start();
        timer.scheduleWithFixedDelay(this::tick, 250, 250, TimeUnit.MILLISECONDS);
        log("info", "started", "port", port(), "receivers", settings.receivers().keySet());
    }

    int port() {
        return server.getAddress().getPort();
    }

    private void tick() {
        try {
            for (Router.Notification n : router.due(clock.millis())) deliver(n);
            file.saveIfChanged(router);
        } catch (Exception e) {
            log("error", "tick_failed", "error", e);
        }
    }

    /**
     * The state is saved after the delivery, not before. A crash in between sends the message again under the same key; the other order
     * could lose it, and a page that never comes is worse than one that comes twice.
     */
    private void deliver(Router.Notification n) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(settings.receivers().get(n.receiver()))).timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json").header("Idempotency-Key", n.key())
                    .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(n))).build();
            int status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status / 100 != 2) throw new IOException("status " + status);
            router.delivered(n, clock.millis());
            sent.increment();
            log("info", "notified", "key", n.key(), "status", n.status(), "firing", n.firing().size(), "resolved", n.resolved().size());
        } catch (IOException e) {
            router.failed(n, clock.millis());
            failures.increment();
            log("error", "delivery_failed", "key", n.key(), "error", e);
        } catch (InterruptedException e) {
            router.failed(n, clock.millis());
            Thread.currentThread().interrupt();
        }
    }

    private void handle(HttpExchange x) throws IOException {
        String route = x.getRequestMethod() + " " + x.getRequestURI().getPath();
        long now = clock.millis();
        switch (route) {
            case "GET /health/live", "GET /health/ready" -> json(x, 200, Map.of("status", "up"));
            case "GET /metrics" -> send(x, 200, "text/plain; version=0.0.4", metrics(now).getBytes());
            case "POST /api/v1/alerts" -> {
                List<Router.Incoming> in = new ArrayList<>();
                for (JsonNode n : body(x)) {
                    Map<String, String> labels = map(n.path("labels"));
                    if (!labels.containsKey("alertname")) throw new IllegalArgumentException("an alert needs the label alertname");
                    in.add(new Router.Incoming(labels, map(n.path("annotations")), Instant.parse(n.path("startsAt").asText()).toEpochMilli(),
                            Instant.parse(n.path("endsAt").asText()).toEpochMilli()));
                }
                router.receive(in, now);
                file.saveIfChanged(router);                          // the sender may forget the alert once we say 200
                json(x, 200, Map.of("accepted", in.size()));
            }
            case "GET /api/v1/alerts" -> json(x, 200, router.read(s -> s.alerts.values().stream().map(a -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("labels", a.labels);
                m.put("annotations", a.annotations);
                m.put("state", a.firing(now) ? "firing" : "resolved");
                m.put("senders", a.endsAt.keySet());
                return m;
            }).toList()));
            case "GET /api/v1/silences" -> json(x, 200, router.read(s -> List.copyOf(s.silences.values())));
            case "POST /api/v1/silences" -> {
                JsonNode n = body(x);
                Map<String, String> match = map(n.path("match"));
                long minutes = n.path("minutes").asLong();
                if (match.isEmpty()) throw new IllegalArgumentException("'match' must name at least one label; a silence for everything is an outage in waiting");
                if (minutes < 1 || minutes > 7 * 24 * 60) throw new IllegalArgumentException("'minutes' must be between 1 and 10080; silences always end");
                if (n.path("by").asText().isBlank() || n.path("reason").asText().isBlank()) throw new IllegalArgumentException("'by' and 'reason' are needed");
                State.Silence s = new State.Silence(UUID.randomUUID().toString(), match, now + minutes * 60_000, n.path("by").asText(), n.path("reason").asText());
                router.silence(s);
                file.saveIfChanged(router);
                json(x, 201, s);
            }
            default -> {
                String prefix = "DELETE /api/v1/silences/";
                if (route.startsWith(prefix) && router.unsilence(route.substring(prefix.length()))) {
                    file.saveIfChanged(router);
                    x.sendResponseHeaders(204, -1);
                } else problem(x, 404, "Not found", "there is nothing at " + route);
            }
        }
    }

    private String metrics(long now) {
        return router.read(s -> "router_alerts_received_total " + router.received + "\nrouter_alerts_merged_total " + router.merged
                + "\nrouter_alerts_firing " + s.alerts.values().stream().filter(a -> a.firing(now)).count() + "\nrouter_groups " + s.groups.size()
                + "\nrouter_silences " + s.silences.size() + "\nrouter_notifications_total " + sent.sum() + "\nrouter_delivery_failures_total " + failures.sum() + "\n");
    }

    private static JsonNode body(HttpExchange x) throws IOException {
        byte[] b = x.getRequestBody().readNBytes(MAX_BODY + 1);
        if (b.length > MAX_BODY) throw new IllegalArgumentException("the body is larger than " + MAX_BODY + " bytes");
        return JSON.readTree(b);
    }

    private static Map<String, String> map(JsonNode n) {
        Map<String, String> out = new HashMap<>();
        n.properties().forEach(e -> out.put(e.getKey(), e.getValue().asText()));
        return out;
    }

    private static void json(HttpExchange x, int status, Object o) throws IOException {
        send(x, status, "application/json", JSON.writeValueAsBytes(o));
    }

    private static void problem(HttpExchange x, int status, String title, String detail) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "about:blank");
        m.put("title", title);
        m.put("status", status);
        m.put("detail", detail);
        send(x, status, "application/problem+json", JSON.writeValueAsBytes(m));
    }

    private static void send(HttpExchange x, int status, String type, byte[] body) throws IOException {
        x.getResponseHeaders().set("Content-Type", type);
        x.sendResponseHeaders(status, body.length);
        x.getResponseBody().write(body);
    }

    static void log(String level, String event, Object... fields) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", Instant.now().toString());
        m.put("level", level);
        m.put("event", event);
        for (int i = 0; i + 1 < fields.length; i += 2) m.put(String.valueOf(fields[i]), String.valueOf(fields[i + 1]));
        System.out.println(JSON.valueToTree(m).toString());
    }

    @Override
    public void close() throws IOException {
        server.stop(1);
        timer.shutdown();
        try {
            timer.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        file.saveIfChanged(router);
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> env = System.getenv();
        Settings s = JSON.readValue(Files.readString(Path.of(env.getOrDefault("CONFIG", "/etc/router/config.json"))), Settings.class);
        Main m = new Main(s, Path.of(env.getOrDefault("DATA_DIR", "/data")).resolve("state.json"), Integer.parseInt(env.getOrDefault("PORT", "8080")), Clock.systemUTC());
        Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().unstarted(() -> {
            try {
                m.close();
            } catch (IOException e) {
                log("error", "stop_failed", "error", e);
            }
        }));
    }
}
