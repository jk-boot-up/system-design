package com.jkbootup.payment.provider;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stands in for a card provider: card field, operations with idempotency keys, signed webhooks, daily settlement report. It can be slow, silent, wrong or
 * away on demand. Addresses below {@code /sim} control it and do not exist at a real provider.
 */
public final class ProviderSimulator {
    private final JsonMapper json = JsonMapper.builder().build();
    private final String apiKey, shopOrigin;
    private final Provider provider;
    private final Webhooks webhooks;
    private volatile long latencyMillis;
    private volatile long awayUntil;                    // while it is in the future every operation answers 503 and nothing is done
    private final HttpServer server;

    ProviderSimulator(int port, String apiKey, String secret, List<String> webhookUrls, String shopOrigin, long latencyMillis, long webhookDelay, Clock clock) throws IOException {
        this.apiKey = apiKey;
        this.shopOrigin = shopOrigin;
        this.latencyMillis = latencyMillis;
        this.webhooks = new Webhooks(webhookUrls, secret, webhookDelay, json);
        this.provider = new Provider(clock, webhooks::announce);
        server = HttpServer.create(new InetSocketAddress(port), 256);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
    }

    public static void main(String[] args) throws IOException {
        var s = new ProviderSimulator(8080, need("PROVIDER_API_KEY"), need("WEBHOOK_SECRET"), Stream.of(System.getenv().getOrDefault("WEBHOOK_URLS", "").split(",")).filter(u -> !u.isBlank()).toList(),
                System.getenv().getOrDefault("SHOP_ORIGIN", "http://localhost:20480"), Long.parseLong(System.getenv().getOrDefault("LATENCY_MS", "30")), 300, Clock.systemUTC());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> s.server.stop(2)));
        s.start();
        System.out.println("provider simulator listens on 8080");
    }

    private static String need(String name) {
        String v = System.getenv(name);
        if (v == null || v.length() < 16) throw new IllegalStateException(name + " needs at least 16 characters");
        return v;
    }

    int start() { server.start(); return server.getAddress().getPort(); }
    void stop() { server.stop(0); }

    private void handle(HttpExchange x) {
        try (x) {
            try {
                route(x);
            } catch (Provider.BadRequest | JacksonException | java.time.format.DateTimeParseException e) {
                send(x, 400, Map.of("error", String.valueOf(e.getMessage()).split("\n")[0]));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } catch (IOException e) {
            // the caller has hung up; that is its right
        }
    }

    private void route(HttpExchange x) throws IOException, InterruptedException {
        String path = x.getRequestURI().getPath(), call = x.getRequestMethod() + " " + path;
        if (call.equals("GET /health")) { send(x, 200, Map.of("status", "UP")); return; }
        if (call.equals("GET /fields/card.html")) { page(x); return; }
        if (call.equals("GET /v1/test-cards")) { send(x, 200, Stream.of(TestCard.values()).map(c -> Map.of("name", c.name(), "number", c.number(), "meaning", c.meaning())).toList()); return; }
        if (call.equals("POST /v1/tokens")) {
            var t = provider.tokenize(body(x).path("number").asString(""));
            send(x, 201, Map.of("token", t.token(), "last4", t.last4()));
            return;
        }
        if (path.startsWith("/sim/")) { control(x, call); return; }

        String auth = x.getRequestHeaders().getFirst("Authorization");
        if (auth == null || !MessageDigest.isEqual(auth.getBytes(StandardCharsets.UTF_8), ("Bearer " + apiKey).getBytes(StandardCharsets.UTF_8))) { send(x, 401, Map.of("error", "unknown key")); return; }
        if (call.equals("POST /v1/operations")) { operation(x); return; }
        if (System.currentTimeMillis() < awayUntil) { send(x, 503, Map.of("error", "away")); return; }
        if (call.startsWith("GET /v1/operations/")) {
            var op = provider.find(path.substring("/v1/operations/".length()));
            if (op == null) send(x, 404, Map.of("error", "never seen"));
            else if (hidden(op)) send(x, 503, Map.of("error", "try later"));
            else send(x, 200, answer(op));
            return;
        }
        if (call.startsWith("GET /v1/settlements/")) { send(x, 200, "text/csv", provider.report(LocalDate.parse(path.substring("/v1/settlements/".length())))); return; }
        send(x, 404, Map.of("error", "no such address"));
    }

    private void operation(HttpExchange x) throws IOException, InterruptedException {
        String key = x.getRequestHeaders().getFirst("Idempotency-Key");
        if (key == null || key.length() < 8 || key.length() > 100) throw new Provider.BadRequest("an Idempotency-Key is needed");
        JsonNode n = body(x);
        if (System.currentTimeMillis() < awayUntil) { send(x, 503, Map.of("error", "away")); return; }
        long wait = latencyMillis;
        if (wait > 0) Thread.sleep(wait / 2 + ThreadLocalRandom.current().nextLong(wait + 1));
        boolean again = provider.find(key) != null;
        var op = provider.operate(key, new Provider.Request(n.path("type").asString(""), n.path("amount").asLong(0), n.path("currency").asString(""),
                n.path("cardToken").asString(null), n.path("chargeRef").asString(null)));
        if (hidden(op)) { send(x, 503, Map.of("error", "try later")); return; }                       // done, but the caller is not told
        if (op.card() == TestCard.ANSWERS_TOO_LATE && !again) Thread.sleep(4000);
        send(x, 200, answer(op));
    }

    private static boolean hidden(Provider.Operation op) {
        return op.card() == TestCard.LOST_CAPTURE && op.request().type().equals("CAPTURE") || op.card() == TestCard.ONLY_WEBHOOK;
    }

    private void control(HttpExchange x, String call) throws IOException {
        switch (call) {
            case "GET /sim/totals" -> { var m = new LinkedHashMap<>(provider.totals()); m.put("webhooksDelivered", webhooks.delivered.get()); send(x, 200, m); }
            case "POST /sim/away" -> { awayUntil = System.currentTimeMillis() + body(x).path("seconds").asLong(0) * 1000; send(x, 200, Map.of("awayUntil", awayUntil)); }
            case "POST /sim/latency" -> { latencyMillis = Math.clamp(body(x).path("millis").asLong(0), 0, 10_000); send(x, 200, Map.of("latencyMillis", latencyMillis)); }
            case "POST /sim/stray-capture" -> { JsonNode n = body(x); send(x, 201, Map.of("providerRef", provider.strayCapture(n.path("amount").asLong(100), n.path("currency").asString("EUR")))); }
            default -> send(x, 404, Map.of("error", "no such control"));
        }
    }

    private static Map<String, Object> answer(Provider.Operation op) {
        return op.succeeded() ? Map.of("status", "succeeded", "providerRef", op.providerRef(), "amount", op.request().amount()) : Map.of("status", "failed", "code", op.code());
    }

    private JsonNode body(HttpExchange x) throws IOException {
        byte[] b = x.getRequestBody().readNBytes(16_385);
        if (b.length > 16_384) throw new Provider.BadRequest("too large");
        return json.readTree(b.length == 0 ? "{}".getBytes(StandardCharsets.UTF_8) : b);
    }

    /** The card field. Only the shop's page may frame it, and the token goes back to that origin only. */
    private void page(HttpExchange x) throws IOException {
        try (InputStream in = ProviderSimulator.class.getResourceAsStream("/card.html")) {
            String html = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("__SHOP_ORIGIN__", shopOrigin);
            x.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; frame-ancestors " + shopOrigin);
            send(x, 200, "text/html; charset=utf-8", html);
        }
    }

    private void send(HttpExchange x, int status, Object body) throws IOException { send(x, status, "application/json", json.writeValueAsString(body)); }
    private static void send(HttpExchange x, int status, String type, String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", type);
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.sendResponseHeaders(status, b.length);
        x.getResponseBody().write(b);
    }
}
