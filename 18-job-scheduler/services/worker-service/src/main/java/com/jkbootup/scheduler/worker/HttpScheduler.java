package com.jkbootup.scheduler.worker;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Talks to any of several scheduler nodes: all are equal, so when one does not answer the next one is asked. */
public final class HttpScheduler implements Scheduler {
    static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
    private final List<String> urls;
    private final String token, workerId;
    private final Collection<String> handlers;
    private final AtomicInteger current = new AtomicInteger();

    public HttpScheduler(List<String> urls, String token, String workerId, Collection<String> handlers) {
        this.urls = urls; this.token = token; this.workerId = workerId; this.handlers = List.copyOf(handlers);
        current.set(Math.floorMod(workerId.hashCode(), urls.size()));        // workers start at different nodes
    }

    @Override public Claim claim(int max, int waitMs) throws IOException, InterruptedException {
        JsonNode r = JSON.readTree(call("/v1/tasks/claim", Map.of("workerId", workerId, "handlers", handlers, "max", max, "waitMs", waitMs), waitMs + 5_000).body());
        return new Claim(r.get("leaseMs").asLong(), r.get("tasks").valueStream().map(t -> JSON.treeToValue(t, Task.class)).toList());
    }

    @Override public Set<UUID> heartbeat(List<Task> held) throws IOException, InterruptedException {
        var tasks = held.stream().map(t -> Map.of("taskId", t.taskId(), "fencingToken", t.fencingToken())).toList();
        JsonNode r = JSON.readTree(call("/v1/tasks/heartbeat", Map.of("workerId", workerId, "tasks", tasks), 3_000).body());
        Set<UUID> ours = new HashSet<>();
        r.get("held").forEach(n -> ours.add(UUID.fromString(n.asString())));
        return ours;
    }

    @Override public boolean end(Task t, Outcome outcome, String error) throws IOException, InterruptedException {
        int status = call("/v1/tasks/" + t.taskId() + "/end", Map.of("fencingToken", t.fencingToken(), "outcome", outcome, "error", error == null ? "" : error), 3_000).statusCode();
        return status != 409 && status != 404;
    }

    private HttpResponse<String> call(String path, Object body, int timeoutMs) throws IOException, InterruptedException {
        int at = current.get();
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(urls.get(at) + path)).timeout(Duration.ofMillis(timeoutMs))
                    .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() >= 500) throw new IOException("the scheduler answered " + r.statusCode());
            if (r.statusCode() >= 400 && r.statusCode() != 409 && r.statusCode() != 404) throw new IllegalStateException("refused with " + r.statusCode() + ": " + r.body());
            return r;
        } catch (IOException e) {
            current.compareAndSet(at, (at + 1) % urls.size());
            throw e;
        }
    }
}
