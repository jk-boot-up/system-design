package com.jkbootup.queue.admin;

import com.jkbootup.queue.broker.Broker;
import com.jkbootup.queue.cluster.ClusterView;
import com.jkbootup.queue.cluster.TopicRequest;
import com.jkbootup.queue.log.LogConfig;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.QueueException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Health, metrics and a look inside, over HTTP. Messages never pass here: they use the binary protocol. */
public final class HttpAdmin implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(HttpAdmin.class);
    private static final int MAX_BODY = 16 << 10;
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    /** What a caller may leave out has a default. */
    public record NewTopic(String name, Integer partitions, Integer replicationFactor, Integer minInSync, Integer segmentBytes, Long retentionMs, Long retentionBytes, Boolean compact) {
        TopicRequest toRequest() {
            var d = LogConfig.DEFAULT;
            int rf = replicationFactor == null ? 3 : replicationFactor;
            var c = new LogConfig(segmentBytes == null ? d.segmentBytes() : segmentBytes, d.segmentMs(), retentionMs == null ? d.retentionMs() : retentionMs,
                    retentionBytes == null ? d.retentionBytes() : retentionBytes, d.indexInterval(), Boolean.TRUE.equals(compact));
            return new TopicRequest(name, partitions == null ? 3 : partitions, rf, minInSync == null ? Math.max(1, rf - 1) : minInSync, c).checked();
        }
    }

    private static final class Problem extends RuntimeException {
        final int status;

        Problem(int status, String detail) {
            super(detail);
            this.status = status;
        }
    }

    private final HttpServer http;
    private final String token;

    private HttpAdmin(int port, String token) throws IOException {
        if (token == null || token.length() < 16) throw new IllegalArgumentException("QUEUE_ADMIN_TOKEN must be set, 16 characters or more");
        this.token = token;
        this.http = HttpServer.create(new InetSocketAddress(port), 64);
        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    }

    public static HttpAdmin forController(int port, String token, Supplier<ClusterView> view) throws IOException {
        var a = new HttpAdmin(port, token);
        a.health(() -> true);
        a.get("/api/v1/cluster", x -> view.get());
        a.http.start();
        return a;
    }

    public static HttpAdmin forBroker(int port, String token, Broker broker) throws IOException {
        var a = new HttpAdmin(port, token);
        a.health(broker::ready);
        a.http.createContext("/metrics", x -> a.answer(x, () -> a.send(x, 200, "text/plain; version=0.0.4; charset=utf-8", broker.metricsText())));
        a.get("/api/v1/cluster", x -> broker.view());
        a.get("/api/v1/partitions", x -> {
            String[] path = x.getRequestURI().getPath().split("/");             // "", api, v1, partitions, topic, partition, segments
            if (path.length == 4) return broker.partitions();
            if (path.length == 7 && path[6].equals("segments") && path[5].matches("\\d{1,4}")) return broker.segments(path[4], Integer.parseInt(path[5]));
            throw new Problem(404, "try /api/v1/partitions or /api/v1/partitions/{topic}/{partition}/segments");
        });
        a.get("/api/v1/groups", x -> {
            String[] path = x.getRequestURI().getPath().split("/");
            if (path.length == 4) return broker.groups().groups();
            if (path.length != 5) throw new Problem(404, "try /api/v1/groups/{group}");
            var s = broker.groups().describe(path[4]);
            var positions = new LinkedHashMap<String, Long>();
            s.positions().forEach((p, offset) -> positions.put(p.toString(), offset));
            return Map.of("group", path[4], "members", s.members(), "positions", positions);
        });
        a.http.createContext("/api/v1/topics", x -> a.answer(x, () -> {
            if (!x.getRequestMethod().equals("POST")) throw new Problem(405, "POST creates a topic; GET /api/v1/cluster lists them");
            a.authorize(x);
            byte[] body = x.getRequestBody().readNBytes(MAX_BODY + 1);
            if (body.length > MAX_BODY) throw new Problem(413, "at most " + MAX_BODY + " bytes");
            NewTopic wish;
            try {
                wish = JSON.readValue(body, NewTopic.class);
            } catch (tools.jackson.core.JacksonException e) {
                throw new Problem(400, "not a valid topic: " + e.getOriginalMessage());
            }
            broker.createTopic(wish.toRequest());
            a.send(x, 201, "application/json", JSON.writeValueAsString(broker.view().topics().get(wish.name())));
        }));
        a.http.start();
        return a;
    }

    private void health(BooleanSupplier ready) {
        http.createContext("/health/live", x -> answer(x, () -> send(x, 200, "application/json", "{\"status\":\"UP\"}")));
        http.createContext("/health/ready", x -> answer(x, () -> {
            boolean up = ready.getAsBoolean();
            send(x, up ? 200 : 503, "application/json", "{\"status\":\"" + (up ? "UP" : "DOWN") + "\"}");
        }));
    }

    private interface Route { Object run(HttpExchange x); }

    private void get(String path, Route route) {
        http.createContext(path, x -> answer(x, () -> {
            if (!x.getRequestMethod().equals("GET")) throw new Problem(405, "only GET");
            send(x, 200, "application/json", JSON.writeValueAsString(route.run(x)));
        }));
    }

    private void authorize(HttpExchange x) {
        String sent = String.valueOf(x.getRequestHeaders().getFirst("Authorization"));
        if (!MessageDigest.isEqual(sent.getBytes(StandardCharsets.UTF_8), ("Bearer " + token).getBytes(StandardCharsets.UTF_8))) throw new Problem(401, "a bearer token is needed");
    }

    private interface Work { void run() throws IOException; }

    private void answer(HttpExchange x, Work work) throws IOException {
        try (x) {
            try {
                work.run();
            } catch (Problem e) {
                problem(x, e.status, e.getMessage());
            } catch (QueueException e) {
                problem(x, status(e.code), e.getMessage());
            } catch (IllegalArgumentException e) {
                problem(x, 400, e.getMessage());
            } catch (RuntimeException e) {
                log.error("{} failed", x.getRequestURI(), e);
                problem(x, 500, "see the log");
            }
        }
    }

    private static int status(ErrorCode c) {
        return switch (c) {
            case TOPIC_EXISTS -> 409;
            case INVALID_REQUEST -> 400;
            case UNKNOWN_PARTITION -> 404;
            case NOT_LEADER -> 421;                         // Misdirected Request: ask the broker that is in charge
            default -> c.retriable ? 503 : 500;
        };
    }

    /** RFC 9457 problem details. */
    private void problem(HttpExchange x, int status, String detail) throws IOException {
        send(x, status, "application/problem+json", JSON.writeValueAsString(Map.of("type", "about:blank", "title", title(status), "status", status, "detail", String.valueOf(detail), "instance", x.getRequestURI().getPath())));
    }

    private static String title(int status) {
        return switch (status) {
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 409 -> "Conflict";
            case 413 -> "Content Too Large";
            case 421 -> "Misdirected Request";
            case 503 -> "Service Unavailable";
            default -> "Internal Server Error";
        };
    }

    private void send(HttpExchange x, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", type);
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
    }

    public int port() { return http.getAddress().getPort(); }

    @Override
    public void close() { http.stop(0); }
}
