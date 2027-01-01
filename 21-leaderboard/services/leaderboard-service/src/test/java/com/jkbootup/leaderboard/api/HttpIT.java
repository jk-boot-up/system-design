package com.jkbootup.leaderboard.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The HTTP contract, with the boards in the hand-written skip list instead of Redis: the rest of the service must not notice the difference. */
@Tag("containers")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"leaderboard.token-secret=0123456789abcdef0123456789abcdef",
        "leaderboard.store=memory", "leaderboard.dev-tokens=true", "leaderboard.top-cache=0ms"})
@Timeout(120)
class HttpIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");
    static { POSTGRES.start(); }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    record Answer(int status, JsonNode body, HttpResponse<String> raw) {}

    @Value("${local.server.port}") int port;
    @Autowired JsonMapper json;
    private final HttpClient http = HttpClient.newHttpClient();

    private Answer call(String method, String path, String token, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Answer(r.statusCode(), r.body().isEmpty() ? null : json.readTree(r.body()), r);
    }

    private String signIn(String player) throws Exception { return call("POST", "/api/v1/dev/token", null, "{\"player\":\"" + player + "\"}").body().get("token").asString(); }

    private Answer play(String token, long score) throws Exception {
        String run = call("POST", "/api/v1/runs", token, null).body().get("token").asString();
        return call("POST", "/api/v1/scores", token, "{\"runToken\":\"" + run + "\",\"score\":" + score + "}");
    }

    @Test
    void aGameFromSignInToTheBoard() throws Exception {
        String me = "p" + UUID.randomUUID(), token = signIn(me);
        Answer score = play(token, 987);
        assertThat(score.status()).isEqualTo(201);
        assertThat(score.body().get("improvedBoards")).hasSize(3);
        Answer top = call("GET", "/api/v1/boards/daily/top?limit=100", null, null);
        assertThat(top.raw().headers().firstValue("Cache-Control")).contains("max-age=1, public");
        assertThat(top.body().toString()).contains(me);
        Answer rank = call("GET", "/api/v1/boards/season/players/" + me, null, null);
        assertThat(rank.body().get("exact").asBoolean()).isTrue();
        assertThat(rank.body().get("score").asLong()).isEqualTo(987);
        assertThat(call("GET", "/api/v1/boards/weekly/players/" + me + "/neighbours?radius=2", null, null).body().get("rows").toString()).contains(me);
        assertThat(call("GET", "/api/v1/boards", null, null).body()).hasSize(3);
    }

    @Test
    void aDoubtfulScoreIsAcceptedButTheReasonIsKeptForModerators() throws Exception {
        String me = "p" + UUID.randomUUID();
        Answer a = play(signIn(me), 2_000_000_000L);
        assertThat(a.status()).isEqualTo(202);
        assertThat(a.body().has("reason")).isFalse();
        Answer reviews = call("GET", "/api/v1/admin/reviews", signIn("admin"), null);
        assertThat(reviews.body().toString()).contains(me).contains("are possible");
        assertThat(call("GET", "/api/v1/admin/reviews", signIn(me), null).status()).isEqualTo(403);
    }

    @Test
    void everyRefusalIsAProblemDocumentWithACode() throws Exception {
        String token = signIn("mira");
        problem(call("POST", "/api/v1/runs", null, null), 401, "sign-in-required");
        problem(call("GET", "/api/v1/boards/hourly/top", null, null), 404, "board-unknown");
        problem(call("GET", "/api/v1/boards/daily/players/nobody", null, null), 404, "player-not-ranked");
        problem(call("POST", "/api/v1/scores", token, "{\"runToken\":\"x\",\"score\":5}"), 422, "run-invalid");
        problem(call("POST", "/api/v1/admin/players/ghost/ban", signIn("admin"), null), 404, "player-unknown");
    }

    private static void problem(Answer a, int status, String code) {
        assertThat(a.status()).isEqualTo(status);
        assertThat(a.raw().headers().firstValue("Content-Type")).contains("application/problem+json");
        assertThat(a.body().get("code").asString()).isEqualTo(code);
    }

    @Test
    void badInputIsRefusedBeforeItReachesTheDatabase() throws Exception {
        String token = signIn("mira");
        assertThat(call("POST", "/api/v1/scores", token, "{\"runToken\":\"x\",\"score\":-1}").status()).isEqualTo(400);
        assertThat(call("POST", "/api/v1/scores", token, "{\"runToken\":\"x\",\"score\":1,\"time\":\"now\"}").status()).isEqualTo(400);
        assertThat(call("GET", "/api/v1/boards/daily/top?limit=101", null, null).status()).isEqualTo(400);
        assertThat(call("GET", "/api/v1/boards/daily/players/a%20b", null, null).status()).isEqualTo(400);
        assertThat(call("POST", "/api/v1/dev/token", null, "{\"player\":\"a b\"}").status()).isEqualTo(400);
    }

    @Test
    void healthAndMetricsAreThere() throws Exception {
        assertThat(call("GET", "/actuator/health/readiness", null, null).status()).isEqualTo(200);
        String metrics = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/prometheus")).build(), HttpResponse.BodyHandlers.ofString()).body();
        assertThat(metrics).contains("leaderboard_cold_shards 0.0").contains("leaderboard_outbox_waiting");
    }
}
