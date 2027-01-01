package com.jkbootup.scheduler.worker;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executors;

/** A small system outside the scheduler that jobs write to: {@code PUT /records/{name}} and {@code GET /records/{name}}. */
public final class TargetServer implements AutoCloseable {
    private final HttpServer server;
    private final FencedStore store = new FencedStore();

    public TargetServer(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/healthz", x -> answer(x, 200, Map.of("status", "UP")));
        server.createContext("/records/", this::records);
        server.start();
    }

    public int port() { return server.getAddress().getPort(); }

    private void records(HttpExchange x) throws IOException {
        String name = x.getRequestURI().getPath().substring("/records/".length());
        if (x.getRequestMethod().equals("GET")) { answer(x, 200, store.get(name)); return; }
        String value = new String(x.getRequestBody().readNBytes(64 * 1024), StandardCharsets.UTF_8);
        String token = x.getRequestHeaders().getFirst("Fencing-Token"), effect = x.getRequestHeaders().getFirst("Idempotency-Key");
        FencedStore.Answer a = store.put(name, value, effect == null ? "" : effect, token == null ? null : Long.valueOf(token));
        Worker.log("target: " + name + " <- '" + value + "' with token " + token + ": " + a);
        answer(x, a == FencedStore.Answer.STALE_TOKEN ? 409 : 200, Map.of("answer", a));
    }

    static void answer(HttpExchange x, int status, Object body) throws IOException {
        byte[] b = body instanceof String s ? s.getBytes(StandardCharsets.UTF_8) : HttpScheduler.JSON.writeValueAsBytes(body);
        x.getResponseHeaders().set("Content-Type", body instanceof String ? "text/plain; version=0.0.4" : "application/json");
        x.sendResponseHeaders(status, b.length);
        try (x; var out = x.getResponseBody()) { out.write(b); }
    }

    @Override public void close() { server.stop(0); }
}
