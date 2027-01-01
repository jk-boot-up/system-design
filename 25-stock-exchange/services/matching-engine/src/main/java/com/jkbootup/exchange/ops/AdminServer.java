package com.jkbootup.exchange.ops;

import com.jkbootup.exchange.ha.ExchangeNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Health, metrics and state over HTTP, for machines and operators. No order ever comes this way. */
public final class AdminServer implements AutoCloseable {
    private final HttpServer server;
    private final ExchangeNode node;
    private final String secret;

    public AdminServer(int port, ExchangeNode node, String secret) throws IOException {
        this.node = node;
        this.secret = secret;
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/health/live", x -> answer(x, node.role() == ExchangeNode.Role.FAILED ? 503 : 200, "text/plain", node.role().name()));
        server.createContext("/health/ready", x -> answer(x, ready() ? 200 : 503, "text/plain", node.role().name()));
        server.createContext("/metrics", x -> answer(x, 200, "text/plain; version=0.0.4", node.metrics()));
        server.createContext("/state", x -> answer(x, 200, "application/json", state()));
        server.createContext("/snapshot", this::snapshot);
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    private boolean ready() {
        return node.role() == ExchangeNode.Role.PRIMARY || node.role() == ExchangeNode.Role.STANDBY && node.connectedToPrimary() && !node.diverged();
    }

    private String state() {
        long[] check = node.checkpoint();
        return """
                {"node":"%s","role":"%s","epoch":%d,"last":%d,"durable":%d,"committed":%d,"events":%d,"standbyInSync":%b,"waitsForStandby":%b,\
                "checkpoint":%d,"digest":"%016x","recoveryMs":%d,"replayed":%d}
                """.formatted(node.nodeId(), node.role(), node.epoch(), node.lastSeq(), node.durable(), node.committed(), node.visibleEvents(), node.standbyInSync(),
                node.waitsForStandby(), check[0], check[1], node.recoveryMillis(), node.replayedCommands());
    }

    private void snapshot(HttpExchange x) throws IOException {
        String token = x.getRequestHeaders().getFirst("Authorization");
        if (!"POST".equals(x.getRequestMethod())) {
            answer(x, 405, "text/plain", "POST only");
        } else if (token == null || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), ("Bearer " + secret).getBytes(StandardCharsets.UTF_8))) {
            answer(x, 401, "text/plain", "the exchange secret is needed");
        } else {
            long begin = System.nanoTime();
            try {
                String name = node.snapshot().get(30, TimeUnit.SECONDS).getFileName().toString();
                answer(x, 200, "application/json", "{\"file\":\"%s\",\"ms\":%d}\n".formatted(name, (System.nanoTime() - begin) / 1_000_000));
            } catch (Exception e) {
                answer(x, 409, "text/plain", "no snapshot: " + e.getMessage());
            }
        }
    }

    private static void answer(HttpExchange x, int code, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", type);
        x.sendResponseHeaders(code, b.length);
        try (var out = x.getResponseBody()) {
            out.write(b);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
