package com.jkbootup.proximity.places;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.proximity.geo.Answer;
import com.jkbootup.proximity.geo.CellIndex;
import com.jkbootup.proximity.geo.Query;
import com.jkbootup.proximity.geo.SpatialIndex;
import com.jkbootup.proximity.world.World;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole service on real stores: ./gradlew test -PwithContainers */
@Tag("containers")
@Timeout(120)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"places.seed-count=20000", "places.poll-interval=200ms", "places.compare=true"})
class PlacesIT {
    @DynamicPropertySource static void stores(DynamicPropertyRegistry r) { Stores.register(r); }

    @LocalServerPort int port;
    @Autowired PlaceStore store;
    @Autowired SpatialIndex index;
    @Autowired JdbcClient db;
    @Autowired StringRedisTemplate redis;
    @Autowired JsonMapper json;
    private final HttpClient http = HttpClient.newHttpClient();

    /** What the load balancer does in production: no question before the node says that its index is loaded. */
    @BeforeEach void ready() throws InterruptedException {
        var last = new AtomicReference<String>("no answer yet");
        try {
            Until.await(Duration.ofSeconds(60), () -> {
                var r = call("GET", "/actuator/health/readiness", null, null);
                last.set(r.statusCode() + " " + r.body());
                return r.statusCode() == 200;
            });
        } catch (AssertionError e) {
            var feed = Thread.getAllStackTraces().entrySet().stream().filter(t -> t.getKey().getName().startsWith("scheduling")).map(t -> t.getKey() + " " + List.of(t.getValue())).toList();
            throw new AssertionError("the node is not ready; last answer: " + last.get() + "; places in the index: " + index.size() + "; feed threads: " + feed, e);
        }
    }

    private HttpResponse<String> call(String method, String path, String user, String body, String... headers) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(20)).method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            if (body != null) b.header("Content-Type", "application/json");
            if (user != null) b.header("Authorization", "Bearer " + json.readTree(call("POST", "/api/v1/dev/token", null, "{\"user\":\"" + user + "\"}").body()).path("token").asString());
            if (headers.length > 0) b.headers(headers);
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode body(HttpResponse<String> r) { return json.readTree(r.body()); }

    private static String draft(String name, double lat, double lng) { return "{\"name\":\"%s\",\"category\":\"cafe\",\"lat\":%s,\"lng\":%s}".formatted(name, lat, lng); }

    private JsonNode create(String name, double lat, double lng) {
        var r = call("POST", "/api/v1/places", "ana", draft(name, lat, lng), "Idempotency-Key", UUID.randomUUID().toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return body(r);
    }

    private JsonNode near(double lat, double lng, int radius) { return body(call("GET", "/api/v1/places/nearby?lat=" + lat + "&lng=" + lng + "&radius=" + radius + "&count=true", null, null)); }

    private void visible(double lat, double lng, int count) throws InterruptedException { Until.await(Duration.ofSeconds(10), () -> near(lat, lng, 100).path("matched").asInt() == count); }

    @Test
    void theIndexAndPostgisGiveTheSameAnswers() {
        assertThat(index.size()).isGreaterThanOrEqualTo(20_000);
        Random r = new Random(3);
        for (World.Region region : World.REGIONS)
            for (double radius : new double[] {300, 3_000, 40_000}) {
                Query q = new Query(World.around(region, r), radius, 50, r.nextBoolean() ? Query.ANY : r.nextInt(8));
                Answer mine = index.within(q), theirs = store.within(q);
                assertThat(mine.matched()).as("%s", q).isEqualTo(theirs.matched());
                for (int i = 0; i < mine.hits().size(); i++) assertThat(mine.hits().get(i).distance()).isCloseTo(theirs.hits().get(i).distance(), org.assertj.core.api.Assertions.within(0.01));
            }
        var c = body(call("GET", "/api/v1/compare?lat=48.2&lng=11.6&radius=2000", null, null));
        assertThat(c.path("allAgree").asBoolean()).isTrue();
        assertThat(c.path("ways").size()).isEqualTo(4);
    }

    @Test
    void aNewPlaceIsFoundThenMovesThenDisappears() throws Exception {
        long id = create("Quiet Kettle", -50, 100).path("id").asLong();
        visible(-50, 100, 1);
        var moved = call("PUT", "/api/v1/places/" + id, "ana", draft("Quiet Kettle", -50.5, 100), "If-Match", "1");
        assertThat(body(moved).path("version").asInt()).isEqualTo(2);
        visible(-50, 100, 0);
        visible(-50.5, 100, 1);
        assertThat(near(-50.5, 100, 100).path("places").get(0).path("place").path("version").asInt()).isEqualTo(2);
        assertThat(call("DELETE", "/api/v1/places/" + id, "ana", null).statusCode()).isEqualTo(204);
        visible(-50.5, 100, 0);
        assertThat(call("GET", "/api/v1/places/" + id, null, null).statusCode()).isEqualTo(404);
    }

    @Test
    void theSameRequestSentTenTimesAtOnceMakesOnePlace() throws Exception {
        String key = UUID.randomUUID().toString();
        List<Callable<Integer>> all = new ArrayList<>();
        for (int i = 0; i < 10; i++) all.add(() -> call("POST", "/api/v1/places", "ana", draft("Once Only", -51, 100), "Idempotency-Key", key).statusCode());
        List<Integer> codes = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(10)) { for (var f : pool.invokeAll(all)) codes.add(f.get()); }
        assertThat(codes).containsOnlyOnce(201).containsOnly(200, 201);
        assertThat(db.sql("SELECT count(*) FROM places WHERE name = 'Once Only'").query(Long.class).single()).isEqualTo(1);
        assertThat(call("POST", "/api/v1/places", "ana", draft("Something Else", -51, 100), "Idempotency-Key", key).statusCode()).isEqualTo(422);
        assertThat(call("POST", "/api/v1/places", "ben", draft("Bens Own", -51.5, 100), "Idempotency-Key", key).statusCode()).isEqualTo(201);
    }

    @Test
    void aChangeBasedOnAnOldVersionIsRefusedAndARetryOfTheSameChangeIsNot() {
        long id = create("Edited Twice", -52, 100).path("id").asLong();
        String mine = draft("Edited by Ana", -52, 100);
        assertThat(call("PUT", "/api/v1/places/" + id, "ana", mine, "If-Match", "1").statusCode()).isEqualTo(200);
        assertThat(body(call("PUT", "/api/v1/places/" + id, "ana", mine, "If-Match", "1")).path("version").asInt()).isEqualTo(2);
        assertThat(call("PUT", "/api/v1/places/" + id, "ana", draft("From an old page", -52, 100), "If-Match", "1").statusCode()).isEqualTo(412);
        assertThat(call("PUT", "/api/v1/places/" + id, "ana", mine).statusCode()).isEqualTo(428);
        assertThat(call("PUT", "/api/v1/places/" + id, "mallory", mine, "If-Match", "2").statusCode()).isEqualTo(403);
        assertThat(call("DELETE", "/api/v1/places/" + id, null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void badQuestionsGetProblemDetails() {
        for (String q : List.of("lat=91&lng=0", "lat=NaN&lng=0", "lat=0&lng=0&radius=0", "lat=0&lng=0&radius=50001", "lat=0&lng=0&limit=51", "lat=0&lng=0&category=castle")) {
            var r = call("GET", "/api/v1/places/nearby?" + q, null, null);
            assertThat(r.statusCode()).as(q).isEqualTo(400);
            assertThat(r.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
            assertThat(body(r).path("code").asString()).isEqualTo("invalid-request");
        }
        var r = call("POST", "/api/v1/places", "ana", draft("x", 95, 0), "Idempotency-Key", UUID.randomUUID().toString());
        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(body(r).path("detail").asString()).contains("latitude");
    }

    // ---- the index feed ----

    /**
     * Transaction A starts first and commits last. A reader that remembers the highest number it has seen reads B, moves on, and never sees A. The
     * horizon waits: it does not pass a transaction that is still running.
     */
    @Test
    void aSlowTransactionIsNotLostByTheHorizonAndIsLostByANaiveCursor() throws Exception {
        long horizon = store.horizon(), naive = horizon - 1;
        try (Connection a = DriverManager.getConnection(Stores.POSTGRES.getJdbcUrl(), Stores.POSTGRES.getUsername(), Stores.POSTGRES.getPassword())) {
            a.setAutoCommit(false);
            a.createStatement().execute("INSERT INTO places (owner, name, category, lat, lng) VALUES ('slow', 'Slow Import', 'park', -53, 100)");
            db.sql("INSERT INTO places (owner, name, category, lat, lng) VALUES ('fast', 'Fast Click', 'park', -54, 100)").update();

            long seen = naive(naive).stream().mapToLong(Long::longValue).max().orElse(naive);
            PlaceStore.Changes during = store.changesSince(horizon);
            assertThat(during.rows()).as("B has to wait for A").noneMatch(c -> c.point().lat() == -54);
            a.commit();

            PlaceStore.Changes after = store.changesSince(during.to());
            assertThat(after.rows()).extracting(c -> c.point().lat()).contains(-53.0, -54.0);
            assertThat(naive(seen)).as("the naive reader has passed A for ever").isEmpty();
        }
        visible(-53, 100, 1);
        visible(-54, 100, 1);
    }

    /** What code that remembers the highest number would read: transactions after the last one it saw. */
    private List<Long> naive(long after) { return db.sql("SELECT changed_by_tx::text::bigint FROM places WHERE changed_by_tx > ?::text::xid8 AND owner IN ('slow', 'fast')").param(Long.toString(after)).query(Long.class).list(); }

    @Test
    void aRowCannotBeRemovedBehindTheBackOfTheNodes() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> db.sql("DELETE FROM places WHERE id = 1").update()).hasMessageContaining("set deleted = true");
    }

    @Test
    void aSecondNodeBuildsTheSameIndexWithoutTalkingToTheFirst() throws Exception {
        CellIndex second = new CellIndex();
        PlacesProperties p = new PlacesProperties("0123456789abcdef0123456789abcdef", false, false, "cells", "", 20_000, Duration.ofSeconds(1), Duration.ofHours(1), Duration.ofMinutes(1), 50_000);
        IndexFeed feed = new IndexFeed(store, second, p, java.time.Clock.systemUTC(), new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
        assertThat(feed.health().getStatus().getCode()).isEqualTo("OUT_OF_SERVICE");
        feed.step();
        assertThat(feed.health().getStatus().getCode()).isEqualTo("UP");
        create("Seen by Both", -55, 100);
        Until.await(Duration.ofSeconds(10), () -> { feed.step(); return second.within(Query.of(-55, 100, 50)).matched() == 1; });
        Query q = new Query(World.VELMORA.centre(), 2_000, 50, Query.ANY);
        assertThat(second.within(q).hits()).isEqualTo(index.within(q).hits());
    }

    // ---- when a store is away ----

    @Test
    void withoutRedisSearchesGoOnAndOnlyAFewWait() throws Exception {
        near(48.2, 11.6, 500);
        Stores.whileFrozen(Stores.REDIS, () -> {
            assertThat(near(48.2, 11.6, 500).path("places").size()).isEqualTo(20);
            long t = System.nanoTime();
            for (int i = 0; i < 5; i++) assertThat(near(48.2 + i * 1e-3, 11.6, 500).path("places").size()).isEqualTo(20);
            assertThat(Duration.ofNanos(System.nanoTime() - t)).isLessThan(Duration.ofSeconds(1));
        });
    }

    @Test
    void withoutTheDatabaseKnownPlacesAreStillFoundAndWritesSaySo() throws Exception {
        assertThat(near(48.21, 11.61, 500).path("places").size()).isEqualTo(20);       // now in the cache
        Until.await(Duration.ofSeconds(5), () -> near(48.21, 11.61, 500).path("places").size() == 20 && !redis.keys("place:*").isEmpty());    // nobody waits for the writing
        Thread.sleep(200);
        Stores.whileFrozen(Stores.POSTGRES, () -> {
            var found = near(48.21, 11.61, 500);
            assertThat(found.path("places").size()).isEqualTo(20);
            assertThat(found.path("partial").asBoolean()).isFalse();
            var r = call("POST", "/api/v1/places", "ana", draft("No Store", -56, 100), "Idempotency-Key", UUID.randomUUID().toString());
            assertThat(r.statusCode()).isEqualTo(503);
            assertThat(r.headers().firstValue("Retry-After")).isPresent();
            assertThat(call("GET", "/actuator/health/readiness", null, null).statusCode()).isEqualTo(200);
        });
        create("Store Is Back", -57, 100);
        visible(-57, 100, 1);
    }

    @Test
    void aCacheEntryOfAnOldVersionIsNeverShown() throws Exception {
        long id = create("Old Name", -58, 100).path("id").asLong();
        visible(-58, 100, 1);
        near(-58, 100, 100);
        Until.await(Duration.ofSeconds(5), () -> redis.hasKey(Details.key(id, 1)));
        call("PUT", "/api/v1/places/" + id, "ana", draft("New Name", -58, 100), "If-Match", "1");
        Until.await(Duration.ofSeconds(10), () -> near(-58, 100, 100).path("places").get(0).path("place").path("name").asString().equals("New Name"));
        assertThat(redis.hasKey(Details.key(id, 1))).as("nobody had to delete it").isTrue();
    }
}
