package com.jkbootup.cache.node;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.StringJoiner;
import java.util.concurrent.Executors;
import java.util.function.Function;

/** Health, metrics and a look inside, over HTTP on a port of its own, so that a flood of cache traffic cannot hide the health check. */
final class AdminServer implements AutoCloseable {
    private record Answer(int status, String type, String body) {
        static Answer json(int status, String body) {
            return new Answer(status, "application/json", body);
        }
    }

    private final CacheNode node;
    private final HttpServer http;

    AdminServer(CacheNode node, int port) throws IOException {
        this.node = node;
        http = HttpServer.create(new InetSocketAddress(port), 16);
        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        route("/health/live", x -> Answer.json(200, "{\"status\":\"UP\"}"));
        route("/health/ready", x -> node.view().serving() ? Answer.json(200, "{\"status\":\"UP\"}")
                : problem(503, "Not serving", "This node is not a member yet, or it cannot hear a majority of the voters."));
        route("/metrics", x -> new Answer(200, "text/plain; version=0.0.4", metrics()));
        route("/cluster", x -> Answer.json(200, cluster()));
        route("/", x -> problem(404, "Not found", "Known paths: /health/live, /health/ready, /metrics, /cluster"));
        http.start();
    }

    private void route(String path, Function<HttpExchange, Answer> f) {
        http.createContext(path, exchange -> {
            try (exchange) {
                Answer a;
                if (!exchange.getRequestMethod().equals("GET")) a = problem(405, "Method not allowed", "Only GET.");
                else a = f.apply(exchange);
                byte[] body = a.body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", a.type);
                exchange.sendResponseHeaders(a.status, body.length);
                exchange.getResponseBody().write(body);
            }
        });
    }

    private static Answer problem(int status, String title, String detail) {
        return new Answer(status, "application/problem+json", "{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status
                + ",\"detail\":\"" + detail + "\"}");
    }

    private String cluster() {
        CacheNode.View view = node.view();
        StringJoiner nodes = new StringJoiner(",", "[", "]");
        view.map().nodes().forEach(n -> nodes.add("\"" + n.id() + "\""));
        StringJoiner hot = new StringJoiner(",", "{", "}");
        node.hotKeys.current().forEach((k, n) -> hot.add("\"" + Log.json(k) + "\":" + n));
        return "{\"node\":\"" + node.self.id() + "\",\"epoch\":" + view.map().epoch() + ",\"serving\":" + view.serving() + ",\"nodes\":" + nodes
                + ",\"entries\":" + node.store.size() + ",\"bytes\":" + node.store.bytes() + ",\"capacityBytes\":" + node.config.capacityBytes()
                + ",\"hotKeys\":" + hot + "}";
    }

    private String metrics() {
        StringBuilder sb = new StringBuilder(4096);
        var s = node.store.stats;
        Metrics.gauge(sb, "cache_entries", node.store.size());
        Metrics.gauge(sb, "cache_bytes", node.store.bytes());
        Metrics.gauge(sb, "cache_capacity_bytes", node.config.capacityBytes());
        Metrics.gauge(sb, "cache_serving", node.view().serving() ? 1 : 0);
        Metrics.gauge(sb, "cache_map_epoch", node.view().map().epoch());
        Metrics.gauge(sb, "cache_map_nodes", node.view().map().nodes().size());
        Metrics.gauge(sb, "cache_hot_keys", node.hotKeys.current().size());
        Metrics.counter(sb, "cache_hits_total", s.hits.sum());
        Metrics.counter(sb, "cache_misses_total", s.misses.sum());
        Metrics.counter(sb, "cache_evictions_total", s.evictions.sum());
        Metrics.counter(sb, "cache_expirations_total", s.expirations.sum());
        Metrics.counter(sb, "cache_leases_granted_total", s.leasesGranted.sum());
        Metrics.counter(sb, "cache_lease_waits_total", s.leaseWaits.sum());
        Metrics.counter(sb, "cache_lease_refusals_total", s.leaseRefusals.sum());
        Metrics.counter(sb, "cache_stale_writes_total", s.staleWrites.sum());
        Metrics.counter(sb, "cache_copies_sent_total", node.replicator.sent.sum());
        Metrics.counter(sb, "cache_copies_failed_total", node.replicator.failed.sum());
        Metrics.counter(sb, "cache_deletes_unconfirmed_total", node.replicator.unconfirmedDeletes.sum());
        Metrics.counter(sb, "cache_entries_moved_total", node.rebalancer.moved.sum());
        Metrics.counter(sb, "cache_errors_total", node.metrics.errors.sum());
        Metrics.counter(sb, "cache_moved_replies_total", node.metrics.moved.sum());
        Metrics.counter(sb, "cache_fenced_requests_total", node.metrics.fenced.sum());
        Metrics.counter(sb, "cache_connections_total", node.metrics.connections.sum());
        Metrics.counter(sb, "cache_connections_refused_total", node.metrics.refusedConnections.sum());
        Metrics.counter(sb, "cache_bad_passwords_total", node.metrics.badPasswords.sum());
        node.metrics.histograms(sb);
        return sb.toString();
    }

    @Override
    public void close() {
        http.stop(0);
    }
}
