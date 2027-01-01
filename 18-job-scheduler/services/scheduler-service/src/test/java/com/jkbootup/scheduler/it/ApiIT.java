package com.jkbootup.scheduler.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The service as it is deployed, over HTTP. */
@Tag("containers")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext
class ApiIT extends PostgresIT {
    private static final String CLIENT = "client-token-of-acme", OTHER = "client-token-of-globex", WORKER = "the-token-of-workers";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newHttpClient();
    @LocalServerPort int port;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> PG.getJdbcUrl() + "&reWriteBatchedInserts=true");
        r.add("spring.datasource.username", PG::getUsername);
        r.add("spring.datasource.password", PG::getPassword);
        r.add("scheduler.client-tokens", () -> "acme:" + CLIENT + ",globex:" + OTHER);
        r.add("scheduler.worker-token", () -> WORKER);
        r.add("scheduler.shard-renew", () -> "500ms");
    }

    private HttpResponse<String> call(String method, String path, String token, String body, String... headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (headers.length > 0) b.headers(headers);
        return http.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static final String SIMPLE = "{\"tasks\":[{\"handler\":\"noop\",\"payload\":{\"n\":1}}]}";

    @Test
    void aJobGoesFromDefinitionToFinishedRun() throws Exception {
        String at = Instant.now().plusSeconds(1).toString();
        assertThat(call("PUT", "/v1/jobs/hello", CLIENT, SIMPLE.replace("{\"tasks", "{\"runAt\":\"" + at + "\",\"tasks")).statusCode()).isEqualTo(200);
        long before = System.nanoTime();
        JsonNode claim = JSON.readTree(call("POST", "/v1/tasks/claim", WORKER, "{\"workerId\":\"w\",\"handlers\":[\"noop\"],\"max\":5,\"waitMs\":15000}").body());
        assertThat(claim.get("tasks")).as("the waiting claim got it").hasSize(1);
        assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(14));
        JsonNode t = claim.get("tasks").get(0);
        assertThat(t.at("/payload/n").asInt()).isEqualTo(1);
        String end = "{\"fencingToken\":" + t.get("fencingToken") + ",\"outcome\":\"SUCCEEDED\"}";
        assertThat(call("POST", "/v1/tasks/" + t.get("taskId").asString() + "/end", WORKER, end).statusCode()).isEqualTo(204);
        assertThat(call("POST", "/v1/tasks/" + t.get("taskId").asString() + "/end", WORKER, end.replace("SUCCEEDED", "FAILED")).statusCode()).isEqualTo(409);
        JsonNode run = JSON.readTree(call("GET", "/v1/runs/" + t.get("runId").asString(), CLIENT, null).body());
        assertThat(run.at("/run/state").asString()).isEqualTo("SUCCEEDED");
        assertThat(run.get("attempts")).hasSize(1);
        assertThat(call("GET", "/v1/runs/" + t.get("runId").asString(), OTHER, null).statusCode()).as("another tenant").isEqualTo(404);
    }

    @Test
    void theDoorIsClosedToWrongTokens() throws Exception {
        assertThat(call("GET", "/v1/jobs", null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/v1/jobs", WORKER, null).statusCode()).isEqualTo(401);
        assertThat(call("POST", "/v1/tasks/claim", CLIENT, "{}").statusCode()).isEqualTo(401);
        assertThat(call("GET", "/actuator/health/readiness", null, null).statusCode()).isEqualTo(200);
    }

    @Test
    void mistakesAreExplained() throws Exception {
        HttpResponse<String> r = call("PUT", "/v1/jobs/bad", CLIENT, "{\"cron\":\"61 * * * *\",\"tasks\":[{\"handler\":\"noop\"}]}");
        assertThat(r.statusCode()).isEqualTo(422);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(r.body()).contains("bad minute field");
        assertThat(call("PUT", "/v1/jobs/bad", CLIENT, "{\"crom\":\"* * * * *\"}").statusCode()).as("a misspelled field").isEqualTo(400);
        call("PUT", "/v1/jobs/x", CLIENT, SIMPLE);
        assertThat(call("POST", "/v1/jobs/x/runs", CLIENT, null).statusCode()).as("no Idempotency-Key").isEqualTo(422);
    }

    @Test
    void runNowIsIdempotentAndCanBeCancelled() throws Exception {
        call("PUT", "/v1/jobs/x", CLIENT, SIMPLE);
        HttpResponse<String> a = call("POST", "/v1/jobs/x/runs", CLIENT, null, "Idempotency-Key", "k1"), b = call("POST", "/v1/jobs/x/runs", CLIENT, null, "Idempotency-Key", "k1");
        assertThat(a.statusCode()).isEqualTo(201);
        assertThat(b.statusCode()).isEqualTo(200);
        String id = JSON.readTree(a.body()).get("id").asString();
        assertThat(JSON.readTree(b.body()).get("id").asString()).isEqualTo(id);
        assertThat(JSON.readTree(call("POST", "/v1/runs/" + id + "/cancel", CLIENT, null).body()).at("/run/state").asString()).isEqualTo("CANCELLED");
        assertThat(call("POST", "/v1/runs/" + id + "/retry", CLIENT, null).statusCode()).isEqualTo(409);
    }

    @Test
    void thePreviewShowsTheChangeOfClocks() throws Exception {
        JsonNode p = JSON.readTree(call("POST", "/v1/schedules/preview", CLIENT, "{\"cron\":\"30 2 * * *\",\"zone\":\"Europe/Berlin\",\"from\":\"2027-03-27T12:00:00Z\",\"count\":2}").body());
        assertThat(p.get(0).get("local").asString()).isEqualTo("2027-03-28T03:00+02:00");
        assertThat(p.get(1).get("local").asString()).isEqualTo("2027-03-29T02:30+02:00");
    }

    @Test
    void theDashboardAndItsNumbersAreThere() throws Exception {
        assertThat(call("GET", "/", null, null).body()).contains("Job scheduler");
        JsonNode c = JSON.readTree(call("GET", "/v1/cluster", CLIENT, null).body());
        assertThat(c.get("shards")).hasSize(64);
        assertThat(c.at("/thisNode/slots").get(0).asString()).hasSize(64);
        assertThat(call("GET", "/actuator/prometheus", null, null).body()).contains("scheduler_fire_lag_seconds", "scheduler_shards_owned");
    }
}
