package com.jkbootup.maps.app;

import com.jkbootup.maps.MapsApplication;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.app.shared.Wire;
import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.match.HmmMatcher;
import com.jkbootup.maps.core.route.Dijkstra;
import com.jkbootup.maps.core.sim.Drive;
import com.jkbootup.maps.core.sim.TrueTraffic;
import org.junit.jupiter.api.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

import java.util.*;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Both roles as separate programs on a real log and a real database: from a position to a changed route. The tests build on each other in order,
 * because each start of the stores costs a quarter of a minute; the last ones take the stores away.
 */
@Tag("containers")
@Timeout(120)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PipelineTest {
    private final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.0").withEnv("KAFKA_HEAP_OPTS", "-Xmx256m -Xms256m");
    private final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-alpine");
    private ConfigurableApplicationContext traffic, navigation;
    private MapWorld world;
    private City.Bridge bridge;

    @BeforeAll
    void start() {
        org.testcontainers.lifecycle.Startables.deepStart(kafka, postgres).join();
        traffic = run("traffic");
        navigation = run("navigation");
        world = navigation.getBean(MapWorld.class);
        RoadGraph g = world.graph();
        bridge = world.city().bridges().stream().min(Comparator.comparingDouble(b -> Math.abs(g.y[g.from[b.eastward()]]))).orElseThrow();
    }

    @AfterAll
    void stop() {
        if (navigation != null) navigation.close();
        if (traffic != null) traffic.close();
        kafka.stop();
        postgres.stop();
    }

    private ConfigurableApplicationContext run(String role) {
        return new SpringApplicationBuilder(MapsApplication.class).run("--maps.role=" + role, "--server.port=0", "--maps.city-size=80", "--maps.kafka=" + kafka.getBootstrapServers(),
                "--maps.operator-token=" + Http.OPERATOR, "--maps.publish-every=1s", "--maps.closures-every=500ms", "--maps.classic-hierarchy=false",
                "--spring.datasource.url=" + postgres.getJdbcUrl(), "--spring.datasource.username=" + postgres.getUsername(), "--spring.datasource.password=" + postgres.getPassword());
    }

    private static String url(ConfigurableApplicationContext c, String path) { return "http://localhost:" + c.getEnvironment().getProperty("local.server.port") + path; }

    private static void await(String what, int seconds, Callable<Boolean> ok) throws Exception {
        for (long end = System.nanoTime() + seconds * 1_000_000_000L; System.nanoTime() < end; Thread.sleep(200)) if (ok.call()) return;
        throw new AssertionError("not within " + seconds + " s: " + what);
    }

    private JsonNode state() throws Exception { return Http.get(url(navigation, "/api/v1/traffic")).json(); }

    private int bridgeKmh() throws Exception {
        for (JsonNode b : state().get("bridges")) if (b.get("name").asString().equals(bridge.name())) return b.get("eastKmh").asInt();
        throw new AssertionError("bridge missing");
    }

    private JsonNode routeOverBridge() throws Exception {
        RoadGraph g = world.graph();
        int a = g.from[bridge.eastward()], b = g.to[bridge.eastward()];
        Http.Answer r = Http.get(url(navigation, "/api/v1/routes?roads=true&from=" + g.projection.lat(g.y[a]) + "," + g.projection.lon(g.x[a]) + "&to=" + g.projection.lat(g.y[b]) + "," + g.projection.lon(g.x[b])));
        assertThat(r.status()).as(r.json().toString()).isEqualTo(200);
        return r.json().get("routes").get(0);
    }

    private static boolean uses(JsonNode route, int road) {
        for (JsonNode r : route.get("roads")) if (r.asInt() == road) return true;
        return false;
    }

    /** Vehicles that have crossed the jammed bridge during the last two minutes, as their phones would report it. */
    private List<Map<String, Object>> jamReports(double factor) {
        RoadGraph g = world.graph();
        TrueTraffic truth = new TrueTraffic(world.city(), 1);
        truth.jam(bridge.eastward(), factor);
        int start = g.nearestNode(g.x[g.from[bridge.eastward()]] - 250, g.y[g.from[bridge.eastward()]]);
        int[] approach = Dijkstra.plain(g, g.freeFlowWeights()).route(start, g.from[bridge.eastward()], false).edges();
        int[] path = Arrays.copyOf(approach, approach.length + 1);
        path[approach.length] = bridge.eastward();
        long now = System.currentTimeMillis();
        List<Map<String, Object>> reports = new ArrayList<>();
        for (int v = 0; v < 12; v++) {
            Drive d = new Drive(g, truth, path, now - 130_000 + v * 2_000, 6, new Random(v));
            List<Map<String, Object>> positions = new ArrayList<>();
            while (d.now() < now - 2_000 && d.advance(2_000)) {
                HmmMatcher.Point p = d.position();
                positions.add(Map.of("lat", g.projection.lat(p.y()), "lon", g.projection.lon(p.x()), "atMillis", p.atMillis()));
            }
            reports.add(Map.of("vehicleId", "test-vehicle-" + v, "positions", positions));
        }
        return reports;
    }

    @Test @Order(1)
    void the_usual_speeds_reach_the_navigation_through_the_database() throws Exception {
        await("usual speeds", 40, () -> state().get("usualSpeedsLearned").asBoolean());
        assertThat(uses(routeOverBridge(), bridge.eastward())).isTrue();
    }

    @Test @Order(2)
    void a_jam_on_the_bridge_is_found_from_positions_alone_and_the_route_gets_longer_or_moves() throws Exception {
        int before = routeOverBridge().get("seconds").asInt();
        Http.Answer a = Http.send("POST", url(traffic, "/api/v1/positions"), Map.of("reports", jamReports(0.06)), null);
        assertThat(a.status()).isEqualTo(202);
        assertThat(a.json().get("positions").asInt()).isGreaterThan(300);
        await("the jam in the weights", 30, () -> bridgeKmh() > 0 && bridgeKmh() < 12);
        JsonNode after = routeOverBridge();
        assertThat(!uses(after, bridge.eastward()) || after.get("seconds").asInt() > 2 * before).isTrue();
        assertThat(after.get("seconds").asInt()).isGreaterThan(before);
    }

    @Test @Order(3)
    void sending_the_same_positions_again_changes_nothing() throws Exception {
        int before = bridgeKmh();
        double counted = counter("counted");
        assertThat(Http.send("POST", url(traffic, "/api/v1/positions"), Map.of("reports", jamReports(0.06)), null).status()).isEqualTo(202);
        Thread.sleep(3_000);
        assertThat(bridgeKmh()).isCloseTo(before, within(3));
        // The second set was driven a few seconds later, so its newest seconds are new; everything that the trackers have seen is dropped.
        assertThat(counter("counted") - counted).isLessThan(counted / 2);
    }

    private double counter(String stage) { return traffic.getBean(io.micrometer.core.instrument.MeterRegistry.class).get("maps.observations").tag("stage", stage).counter().count(); }

    @Test @Order(4)
    void a_new_traffic_node_rebuilds_the_same_speeds_from_the_log() throws Exception {
        int before = bridgeKmh();
        traffic.close();
        traffic = run("traffic");
        long started = System.currentTimeMillis();
        await("a report of the new node", 40, () -> System.currentTimeMillis() - state().get("ageSeconds").asDouble() * 1000 > started && bridgeKmh() > 0);
        assertThat(bridgeKmh()).isCloseTo(before, within(4));
    }

    @Test @Order(5)
    void a_new_navigation_node_knows_the_traffic_at_once() throws Exception {
        try (ConfigurableApplicationContext second = run("navigation")) {
            await("traffic on the new node", 15, () -> Http.get(url(second, "/api/v1/traffic")).json().get("roadsMeasured").asInt() > 0);
        }
    }

    @Test @Order(6)
    void a_closed_bridge_is_avoided_until_it_opens_and_the_call_may_be_repeated() throws Exception {
        String path = url(traffic, "/api/v1/closures/works-1");
        Map<String, Object> body = Map.of("bridge", bridge.name(), "reason", "repairs");
        assertThat(Http.send("PUT", path, body, null).status()).isEqualTo(401);
        assertThat(Http.send("PUT", path, body, "a-wrong-token-of-some-length").status()).isEqualTo(401);
        assertThat(Http.send("PUT", path, body, Http.OPERATOR).status()).isEqualTo(201);
        assertThat(Http.send("PUT", path, body, Http.OPERATOR).status()).isEqualTo(200);
        Http.Answer other = Http.send("PUT", path, Map.of("bridge", bridge.name(), "reason", "another reason"), Http.OPERATOR);
        assertThat(other.status()).isEqualTo(409);
        await("closure", 10, () -> state().get("closedRoads").asInt() == 2);
        assertThat(uses(routeOverBridge(), bridge.eastward())).isFalse();
        assertThat(Http.send("DELETE", path, null, Http.OPERATOR).status()).isEqualTo(204);
        await("open again", 10, () -> state().get("closedRoads").asInt() == 0);
    }

    @Test @Order(7)
    void arrivals_are_counted_once() throws Exception {
        String path = url(traffic, "/api/v1/trips/" + UUID.randomUUID() + "/arrival");
        for (int i = 0; i < 3; i++) assertThat(Http.send("PUT", path, Map.of("metres", 4_000, "predictedSeconds", 550, "actualSeconds", 500), null).status()).isEqualTo(204);
        JsonNode a = Http.get(url(traffic, "/api/v1/trips/accuracy")).json();
        assertThat(a.get("trips").asInt()).isEqualTo(1);
        assertThat(a.get("meanAbsoluteErrorPercent").asDouble()).isEqualTo(10.0);
    }

    @Test @Order(8)
    void a_damaged_message_does_not_stop_the_pipeline() throws Exception {
        try (var p = com.jkbootup.maps.app.shared.Log.producer(kafka.getBootstrapServers())) {
            for (String topic : List.of(Wire.POSITIONS, Wire.OBSERVATIONS, Wire.SPEEDS)) p.send(new org.apache.kafka.clients.producer.ProducerRecord<>(topic, 0, new byte[] {99}, new byte[] {7, 7, 7})).get();
        }
        long at = System.currentTimeMillis();
        await("a report after the damage", 15, () -> System.currentTimeMillis() - state().get("ageSeconds").asDouble() * 1000 > at + 1_500);
    }

    @Test @Order(9)
    void bad_positions_are_refused_and_wrong_clocks_ignored() throws Exception {
        long now = System.currentTimeMillis();
        String path = url(traffic, "/api/v1/positions");
        assertThat(Http.send("POST", path, "{\"reports\":[]}", null).status()).isEqualTo(400);
        assertThat(Http.send("POST", path, Map.of("reports", List.of(Map.of("vehicleId", "short", "positions", List.of(Map.of("lat", 12, "lon", -38, "atMillis", now))))), null).status()).isEqualTo(400);
        assertThat(Http.send("POST", path, Map.of("reports", List.of(Map.of("vehicleId", "test-vehicle", "positions", List.of(Map.of("lat", 12, "lon", -38, "atMillis", now + 3_600_000))))), null).json().get("positions").asInt()).isZero();
    }

    @Test @Order(10)
    void without_the_database_routes_go_on_and_writes_are_refused_clearly() throws Exception {
        postgres.stop();
        assertThat(routeOverBridge().get("seconds").asInt()).isPositive();
        Http.Answer a = Http.send("PUT", url(traffic, "/api/v1/closures/works-2"), Map.of("bridge", bridge.name(), "reason", "x"), Http.OPERATOR);
        assertThat(a.status()).isEqualTo(503);
        assertThat(a.header("Retry-After")).isNotNull();
        assertThat(a.json().get("code").asString()).isEqualTo("store-unavailable");
    }

    @Test @Order(11)
    void without_the_log_routes_go_on_and_positions_are_refused_quickly() throws Exception {
        kafka.stop();
        long began = System.nanoTime();
        long now = System.currentTimeMillis();
        Http.Answer a = Http.send("POST", url(traffic, "/api/v1/positions"), Map.of("reports", List.of(Map.of("vehicleId", "test-vehicle", "positions", List.of(Map.of("lat", 12, "lon", -38, "atMillis", now))))), null);
        assertThat(a.status()).isEqualTo(503);
        assertThat((System.nanoTime() - began) / 1_000_000_000).isLessThan(5);
        assertThat(routeOverBridge().get("seconds").asInt()).isPositive();
        assertThat(Http.get(url(navigation, "/actuator/health/readiness")).status()).isEqualTo(200);
    }
}
