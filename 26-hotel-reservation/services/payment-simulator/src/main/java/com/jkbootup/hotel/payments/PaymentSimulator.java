package com.jkbootup.hotel.payments;

import com.jkbootup.hotel.payments.Ledger.Charge;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Stands in for a payment provider, as a process of its own, so that it can be slow, unreachable or restarted like a real one.
 *
 * <pre>
 * POST /charges              key, amountCents, currency, token   (form fields)
 * GET  /charges/{key}        what happened to this key
 * POST /charges/{key}/void   refuse this key if it was never charged
 * POST /charges/{key}/refund cents
 * GET  /health, /balance
 * </pre>
 * Tokens: {@code pay_ok} is approved, {@code pay_declined} is refused, {@code pay_slow} is approved, but the answer comes after the caller gave up.
 */
public final class PaymentSimulator {
    private PaymentSimulator() {}

    public static void main(String[] args) throws IOException {
        String dir = System.getenv().getOrDefault("DATA_DIR", "/data");
        Duration slow = Duration.parse(System.getenv().getOrDefault("SLOW_ANSWER", "PT8S"));
        HttpServer server = start(Integer.parseInt(System.getenv().getOrDefault("PORT", "8090")), new Ledger(Path.of(dir, "ledger.tsv")), slow);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(1)));
        System.out.println("payment-simulator listens on " + server.getAddress().getPort());
    }

    public static HttpServer start(int port, Ledger ledger, Duration slow) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/health", x -> send(x, 200, "{\"status\":\"UP\"}"));
        server.createContext("/balance", x -> send(x, 200, "{\"balanceCents\":" + ledger.balance() + "}"));
        server.createContext("/charges", x -> {
            try { charges(x, ledger, slow); }
            catch (Ledger.KeyReused e) { send(x, 409, "{\"error\":\"KEY_REUSED\"}"); }
            catch (IllegalArgumentException e) { send(x, 400, "{\"error\":\"INVALID_REQUEST\"}"); }
        });
        server.start();
        return server;
    }

    private static void charges(HttpExchange x, Ledger ledger, Duration slow) throws IOException {
        String[] path = x.getRequestURI().getPath().split("/");      // "", charges, {key}, action
        boolean post = x.getRequestMethod().equals("POST");
        Map<String, String> form = post ? form(x) : Map.of();
        if (path.length == 2 && post) {
            String token = need(form, "token");
            Charge c = ledger.charge(need(form, "key"), Long.parseLong(need(form, "amountCents")), need(form, "currency"), token);
            if ("pay_slow".equals(token)) pause(slow);       // the money has moved; only the answer is late
            send(x, 200, json(c));
        } else if (path.length == 3 && !post) {
            var c = ledger.find(path[2]);
            send(x, c.isPresent() ? 200 : 404, c.map(PaymentSimulator::json).orElse("{\"error\":\"NOT_FOUND\"}"));
        } else if (path.length == 4 && post && path[3].equals("void")) {
            send(x, 200, json(ledger.voidKey(path[2])));
        } else if (path.length == 4 && post && path[3].equals("refund")) {
            var c = ledger.refund(path[2], Long.parseLong(need(form, "cents")));
            send(x, c.isPresent() ? 200 : 404, c.map(PaymentSimulator::json).orElse("{\"error\":\"NOT_FOUND\"}"));
        } else send(x, 404, "{\"error\":\"NOT_FOUND\"}");
    }

    private static String need(Map<String, String> form, String name) {
        String v = form.get(name);
        if (v == null || !v.matches("[A-Za-z0-9:_-]{1,80}")) throw new IllegalArgumentException(name);
        return v;
    }

    private static Map<String, String> form(HttpExchange x) throws IOException {
        Map<String, String> out = new HashMap<>();
        for (String pair : new String(x.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8).split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) out.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    private static void pause(Duration d) {
        try { Thread.sleep(d); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static String json(Charge c) {
        return "{\"key\":\"%s\",\"status\":\"%s\",\"reference\":\"%s\",\"amountCents\":%d,\"refundedCents\":%d}".formatted(c.key(), c.status(), c.reference(), c.amountCents(), c.refundedCents());
    }

    private static void send(HttpExchange x, int status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", "application/json");
        try (x) {
            x.sendResponseHeaders(status, b.length);
            x.getResponseBody().write(b);
        }
    }
}
