package com.jkbootup.adclicks.aggregator;

import com.jkbootup.adclicks.aggregator.stream.Worker;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Health, metrics and the ads that are hot now. Four small answers do not need a web framework. */
final class Admin implements AutoCloseable {
    private final HttpServer server;

    Admin(int port, PrometheusMeterRegistry metrics, Supplier<Worker> worker) throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 16);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/health/live", x -> {
            Worker w = worker.get();
            boolean ok = w == null || w.isAlive();
            answer(x, ok ? 200 : 503, "application/json", "{\"status\":\"" + (ok ? "UP" : "DOWN") + "\"}");
        });
        server.createContext("/health/ready", x -> answer(x, worker.get() == null ? 503 : 200, "application/json",
                "{\"status\":\"" + (worker.get() == null ? "DOWN" : "UP") + "\"}"));
        server.createContext("/metrics", x -> answer(x, 200, "text/plain; version=0.0.4", metrics.scrape()));
        server.createContext("/hot", x -> {
            Worker w = worker.get();
            String rows = w == null ? "" : w.hot().stream()
                    .map(l -> "{\"adId\":\"" + l.adId() + "\",\"clicksPerSecond\":" + l.clicksPerSecond() + "}").collect(Collectors.joining(","));
            answer(x, 200, "application/json", "[" + rows + "]");
        });
        server.start();
    }

    private static void answer(HttpExchange x, int status, String type, String body) throws IOException {
        try (x) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().set("Content-Type", type);
            x.sendResponseHeaders(status, bytes.length);
            x.getResponseBody().write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(1);
    }
}
