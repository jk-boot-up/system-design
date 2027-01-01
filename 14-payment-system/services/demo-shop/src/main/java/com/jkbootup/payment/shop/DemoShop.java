package com.jkbootup.payment.shop;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A small shop that uses the payment service the way a merchant would. Its page shows the provider's card field in a frame, gets a token from it, and
 * this server, which alone holds the merchant key, asks for the payment. The price comes from here and never from the browser.
 */
public final class DemoShop {
    private static final Map<String, Long> PRICES = Map.of("tea", 1250L, "lamp", 4990L, "chair", 12900L);
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9_-]{8,80}");

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
    private final String payments, operatorKey, providerOrigin;
    private final HttpServer server;
    private String merchantKey;

    DemoShop(int port, String payments, String operatorKey, String providerOrigin) throws IOException {
        this.payments = payments; this.operatorKey = operatorKey; this.providerOrigin = providerOrigin;
        server = HttpServer.create(new InetSocketAddress(port), 64);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
    }

    public static void main(String[] args) throws IOException {
        var env = System.getenv();
        var shop = new DemoShop(8080, env.getOrDefault("PAYMENTS_URL", "http://localhost:20481"), env.getOrDefault("PAYMENT_OPERATOR_KEY", ""), env.getOrDefault("PROVIDER_ORIGIN", "http://localhost:20490"));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> shop.server.stop(1)));
        shop.start();
        System.out.println("demo shop listens on 8080");
    }

    int start() { server.start(); return server.getAddress().getPort(); }
    void stop() { server.stop(0); }

    private void handle(HttpExchange x) {
        try (x) {
            try {
                String path = x.getRequestURI().getPath(), call = x.getRequestMethod() + " " + path;
                if (call.equals("GET /health")) send(x, 200, "application/json", "{\"status\":\"UP\"}");
                else if (call.equals("GET /")) page(x);
                else if (call.equals("POST /api/pay")) pay(x);
                else if (call.equals("GET /api/balance")) forward(x, "GET", "/v1/balance", null, null);
                else if (path.startsWith("/api/payments/")) existing(x, call, path.substring("/api/payments/".length()));
                else send(x, 404, "application/json", "{}");
            } catch (JacksonException e) {
                send(x, 400, "application/json", "{\"detail\":\"not JSON\"}");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } catch (IOException e) {
            // the browser left, or the payment service is away; the page asks again with the same key
            try { send(x, 502, "application/json", "{\"detail\":\"the payment service cannot be reached\"}"); } catch (IOException gone) { /* nothing to tell anybody */ }
        }
    }

    /** The key comes from the page, made when the order was opened: pressing twice, or a reload, asks for the same payment and not for a second one. */
    private void pay(HttpExchange x) throws IOException, InterruptedException {
        JsonNode n = json.readTree(x.getRequestBody().readNBytes(4096));
        Long price = PRICES.get(n.path("item").asString(""));
        String token = n.path("token").asString(""), order = n.path("order").asString("");
        if (price == null || !SAFE.matcher(token).matches() || !SAFE.matcher(order).matches()) { send(x, 400, "application/json", "{\"detail\":\"item, token and order are needed\"}"); return; }
        forward(x, "POST", "/v1/payments", "order-" + order, json.writeValueAsString(Map.of("orderId", order, "amount", price, "currency", "EUR", "cardToken", token)));
    }

    private void existing(HttpExchange x, String call, String rest) throws IOException, InterruptedException {
        if (!rest.matches("[0-9a-f-]{36}(/ledger|/refunds)?")) { send(x, 404, "application/json", "{}"); return; }
        if (call.startsWith("POST") && rest.endsWith("/refunds")) forward(x, "POST", "/v1/payments/" + rest, "refund-all-" + rest.substring(0, 36), "{}");
        else if (call.startsWith("GET")) forward(x, "GET", "/v1/payments/" + rest, null, null);
        else send(x, 405, "application/json", "{}");
    }

    private void forward(HttpExchange x, String method, String path, String key, String body) throws IOException, InterruptedException {
        var b = HttpRequest.newBuilder(URI.create(payments + path)).timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + merchantKey()).header("Content-Type", "application/json");
        if (key != null) b.header("Idempotency-Key", key);
        var r = http.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        r.headers().firstValue("Idempotent-Replay").ifPresent(v -> x.getResponseHeaders().set("Idempotent-Replay", v));
        send(x, r.statusCode(), "application/json", r.body());
    }

    /** Local convenience: the shop registers itself as a merchant when it is used for the first time. A real merchant gets its key from the operator and never sees the operator's. */
    private synchronized String merchantKey() throws IOException, InterruptedException {
        if (merchantKey == null) {
            var r = http.send(HttpRequest.newBuilder(URI.create(payments + "/v1/operator/merchants")).timeout(Duration.ofSeconds(5)).header("Authorization", "Bearer " + operatorKey).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Demo shop\",\"feeBps\":290,\"feeFixed\":30}")).build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 201) throw new IOException("the shop could not register: " + r.statusCode());
            merchantKey = json.readTree(r.body()).path("apiKey").asString();
        }
        return merchantKey;
    }

    private void page(HttpExchange x) throws IOException {
        try (InputStream in = DemoShop.class.getResourceAsStream("/shop.html")) {
            x.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; frame-src " + providerOrigin + "; frame-ancestors 'none'");
            send(x, 200, "text/html; charset=utf-8", new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("__PROVIDER_ORIGIN__", providerOrigin));
        }
    }

    private static void send(HttpExchange x, int status, String type, String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", type);
        x.sendResponseHeaders(status, b.length);
        x.getResponseBody().write(b);
    }
}
