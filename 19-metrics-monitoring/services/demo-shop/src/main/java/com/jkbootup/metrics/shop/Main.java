package com.jkbootup.metrics.shop;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

/** A shop that reports metrics, a fleet of made-up machines and an inbox for alerts, all for trying out the monitoring system. */
public final class Main implements AutoCloseable {
    private final ShopMetrics metrics = new ShopMetrics(new SplittableRandom(19));
    private final Inbox inbox = new Inbox();
    private final HttpServer server;
    private final ScheduledExecutorService customers = Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().daemon().unstarted(r));
    private volatile Faults faults = Faults.NONE;

    public Main(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 256);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", x -> {
            try (x) {
                try {
                    handle(x);
                } catch (IllegalArgumentException e) {
                    send(x, 400, "text/plain", String.valueOf(e.getMessage()));
                }
            }
        });
        server.start();
        customers.scheduleAtFixedRate(() -> metrics.advance(0.1, faults), 100, 100, TimeUnit.MILLISECONDS);
    }

    int port() {
        return server.getAddress().getPort();
    }

    private void handle(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath(), method = x.getRequestMethod();
        Map<String, String> p = params(x);
        if (path.startsWith("/fleet/") && path.endsWith("/metrics")) {
            int machine = Integer.parseInt(path.substring(7, path.length() - 8));
            send(x, 200, "text/plain; version=0.0.4", Fleet.text(machine, Integer.parseInt(System.getenv().getOrDefault("FLEET_SERIES", "500")), System.currentTimeMillis()));
            return;
        }
        switch (method + " " + path) {
            case "GET /health/live", "GET /health/ready" -> send(x, 200, "application/json", "{\"status\":\"up\"}");
            case "GET /metrics" -> {
                if (faults.down()) send(x, 503, "text/plain", "the shop is closed");
                else send(x, 200, "text/plain; version=0.0.4", metrics.text());
            }
            case "POST /faults" -> {
                Faults f = p.containsKey("clear") ? Faults.NONE : faults;
                faults = new Faults(number(p, "errorRate", f.errorRate()), number(p, "latencyMs", f.extraLatencyMs()),
                        p.containsKey("down") ? Boolean.parseBoolean(p.get("down")) : f.down(), (int) number(p, "users", f.userLabels()), number(p, "rps", f.requestsPerSecond()));
                send(x, 200, "text/plain", faults.toString());
            }
            case "POST /inbox" -> {
                String body = new String(x.getRequestBody().readNBytes(1 << 20), StandardCharsets.UTF_8);
                boolean ok = inbox.receive(x.getRequestHeaders().getFirst("Idempotency-Key"), body);
                send(x, ok ? 200 : 503, "text/plain", ok ? "thank you" : "the pager is out of order");
            }
            case "GET /inbox" -> send(x, 200, "application/json", inbox.json());
            case "DELETE /inbox" -> {
                inbox.clear();
                send(x, 200, "text/plain", "empty");
            }
            case "POST /inbox/broken" -> {
                inbox.broken(Boolean.parseBoolean(p.getOrDefault("value", "true")));
                send(x, 200, "text/plain", "ok");
            }
            default -> send(x, 404, "text/plain", "nothing here");
        }
    }

    private static double number(Map<String, String> p, String name, double otherwise) {
        return p.containsKey(name) ? Double.parseDouble(p.get(name)) : otherwise;
    }

    private static Map<String, String> params(HttpExchange x) {
        Map<String, String> out = new HashMap<>();
        String q = x.getRequestURI().getQuery();
        if (q != null) for (String kv : q.split("&")) {
            int eq = kv.indexOf('=');
            out.put(eq < 0 ? kv : kv.substring(0, eq), eq < 0 ? "" : kv.substring(eq + 1));
        }
        return out;
    }

    private static void send(HttpExchange x, int status, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", type);
        String accept = x.getRequestHeaders().getFirst("Accept-Encoding");
        if (b.length > 2000 && accept != null && accept.contains("gzip")) {   // metric texts repeat themselves and shrink about tenfold
            ByteArrayOutputStream z = new ByteArrayOutputStream(b.length / 8);
            try (GZIPOutputStream g = new GZIPOutputStream(z)) {
                g.write(b);
            }
            b = z.toByteArray();
            x.getResponseHeaders().set("Content-Encoding", "gzip");
        }
        x.sendResponseHeaders(status, b.length);
        x.getResponseBody().write(b);
    }

    @Override
    public void close() {
        server.stop(1);
        customers.shutdownNow();
    }

    public static void main(String[] args) throws IOException {
        Main m = new Main(Integer.parseInt(System.getenv().getOrDefault("PORT", "8080")));
        Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().unstarted(m::close));
        System.out.println("{\"event\":\"started\",\"port\":" + m.port() + "}");
    }
}
