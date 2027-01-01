package com.jkbootup.judge.runner.agent;

import com.jkbootup.judge.runner.agent.Messages.Beat;
import com.jkbootup.judge.runner.agent.Messages.Claim;
import com.jkbootup.judge.runner.agent.Messages.Release;
import com.jkbootup.judge.runner.agent.Messages.Result;
import com.jkbootup.judge.runner.agent.Messages.Task;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Calls judge-service. The agent always asks; nobody ever connects to a runner, so a runner needs no open port and no address. */
class JudgeApi {
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();
    private final JsonMapper json = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private final String base, token;

    JudgeApi(String base, String token) {
        this.base = base;
        this.token = token;
    }

    /** Waits on the server for up to {@code waitSeconds}: work starts in milliseconds without a storm of questions. */
    Optional<Task> claim(String runner, int waitSeconds) throws IOException, InterruptedException {
        var r = post("/internal/v1/tasks/claim", new Claim(runner, waitSeconds), Duration.ofSeconds(waitSeconds + 10L));
        if (r.statusCode() == 204) return Optional.empty();
        return Optional.of(json.readValue(expect(r, 200).body(), Task.class));
    }

    byte[] blob(String sha256) throws IOException, InterruptedException {
        var r = http.send(request("/internal/v1/blobs/" + sha256, Duration.ofSeconds(20)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        return expect(r, 200).body();
    }

    /** False: this attempt is over (cancelled, or given to somebody else), so stop working on it. */
    boolean beat(Task t, String runner) throws IOException, InterruptedException {
        var r = post("/internal/v1/tasks/" + t.taskId() + "/heartbeat", new Beat(t.attempt(), runner), Duration.ofSeconds(5));
        if (r.statusCode() == 409) return false;
        expect(r, 204);
        return true;
    }

    /** False: the result came too late and was refused. Sending the same result twice is harmless. */
    boolean finish(Task t, Result result) throws IOException, InterruptedException {
        var r = post("/internal/v1/tasks/" + t.taskId() + "/result", result, Duration.ofSeconds(20));
        if (r.statusCode() == 409) return false;
        expect(r, 204);
        return true;
    }

    void release(Task t, String runner, String reason) throws IOException, InterruptedException {
        post("/internal/v1/tasks/" + t.taskId() + "/release", new Release(t.attempt(), runner, reason), Duration.ofSeconds(5));
    }

    private HttpResponse<byte[]> post(String path, Object body, Duration timeout) throws IOException, InterruptedException {
        return http.send(request(path, timeout).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpRequest.Builder request(String path, Duration timeout) {
        return HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout).header("Authorization", "Bearer " + token);
    }

    private static <T> HttpResponse<T> expect(HttpResponse<T> r, int status) throws IOException {
        if (r.statusCode() != status) throw new IOException("judge-service answered " + r.statusCode() + " to " + r.uri().getPath());
        return r;
    }
}
