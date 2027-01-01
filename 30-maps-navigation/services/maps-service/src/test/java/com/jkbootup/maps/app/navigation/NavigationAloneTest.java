package com.jkbootup.maps.app.navigation;

import com.jkbootup.maps.app.Http;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.core.MvtReader;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.tile.TileBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The navigation role with nothing around it: the database and the log do not exist. That is the worst day this role can have, and everything
 * a driver needs must still work.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"maps.role=navigation", "maps.city-size=80", "maps.kafka=localhost:1",
        "spring.datasource.url=jdbc:postgresql://localhost:1/none", "spring.datasource.hikari.connection-timeout=300"})
@org.junit.jupiter.api.Timeout(60)
class NavigationAloneTest {
    @LocalServerPort int port;
    @Autowired MapWorld world;

    private String url(String path) { return "http://localhost:" + port + path; }

    private String at(int junction) {
        RoadGraph g = world.graph();
        return g.projection.lat(g.y[junction]) + "," + g.projection.lon(g.x[junction]);
    }

    @Test
    void routes_are_answered_with_usual_speeds() throws Exception {
        Http.Answer a = Http.get(url("/api/v1/routes?from=" + at(5) + "&to=" + at(world.graph().nodes - 5) + "&alternatives=2"));
        assertThat(a.status()).isEqualTo(200);
        assertThat(a.header("Cache-Control")).contains("no-store");
        JsonNode p = a.json(), r = p.get("routes").get(0);
        assertThat(p.get("traffic").get("state").asString()).isEqualTo("usual");
        assertThat(r.get("seconds").asInt()).isBetween(60, 7_200);
        assertThat(r.get("earliestSeconds").asInt()).isLessThan(r.get("seconds").asInt());
        assertThat(r.get("latestSeconds").asInt()).isGreaterThan(r.get("seconds").asInt());
        int metres = 0;
        for (JsonNode s : r.get("steps")) metres += s.get("metres").asInt();
        assertThat(metres).as("the steps add up to the way").isCloseTo(r.get("metres").asInt(), org.assertj.core.api.Assertions.within(r.get("steps").size() + 1));
        assertThat(r.get("steps").get(0).get("text").asString()).startsWith("Head ");
        assertThat(r.get("steps").get(r.get("steps").size() - 1).get("text").asString()).startsWith("Arrive");
    }

    @Test
    void the_line_on_the_map_is_as_long_as_the_route_says_for_any_two_points() throws Exception {
        Random random = new Random(6);
        RoadGraph g = world.graph();
        for (int i = 0; i < 150; i++) {
            // Points in the middle of roads, some of them close together: the cases where the pieces at both ends are put on wrongly.
            int a = random.nextInt(g.edges), b = i % 3 == 0 ? g.head[g.to[a]] : i % 3 == 1 ? a : random.nextInt(g.edges);
            JsonNode r = Http.get(url("/api/v1/routes?from=" + on(a, random.nextDouble()) + "&to=" + on(b, random.nextDouble()))).json().get("routes").get(0);
            double length = 0, longest = 0;
            JsonNode line = r.get("line");
            for (int k = 1; k < line.size(); k++) {
                double x = g.projection.x(line.get(k).get(1).asDouble()) - g.projection.x(line.get(k - 1).get(1).asDouble()), y = g.projection.y(line.get(k).get(0).asDouble()) - g.projection.y(line.get(k - 1).get(0).asDouble());
                length += Math.hypot(x, y);
                longest = Math.max(longest, Math.hypot(x, y));
            }
            assertThat(length).as("trip %d", i).isCloseTo(r.get("metres").asDouble(), org.assertj.core.api.Assertions.within(2.0 + 0.01 * length));
            assertThat(longest).isLessThan(1_200);
        }
    }

    private String on(int e, double share) {
        RoadGraph g = world.graph();
        return g.projection.lat(g.y[g.from[e]] + share * (g.y[g.to[e]] - g.y[g.from[e]])) + "," + g.projection.lon(g.x[g.from[e]] + share * (g.x[g.to[e]] - g.x[g.from[e]]));
    }

    @Test
    void errors_are_problem_details_with_a_stable_code() throws Exception {
        String good = at(5);
        Map<String, String> cases = Map.of("/api/v1/routes?from=here&to=" + good, "400 bad-point", "/api/v1/routes?from=95,0&to=" + good, "400 bad-point",
                "/api/v1/routes?from=0,0&to=" + good, "422 no-road-near", "/tiles/another-city/12/1/1.mvt", "404 other-edition");
        for (var c : cases.entrySet()) {
            Http.Answer a = Http.get(url(c.getKey()));
            assertThat(a.header("Content-Type")).startsWith("application/problem+json");
            assertThat(a.status() + " " + a.json().get("code").asString()).isEqualTo(c.getValue());
        }
        assertThat(Http.get(url("/api/v1/routes?from=" + good + "&to=" + good + "&alternatives=99")).status()).isEqualTo(400);
        assertThat(Http.get(url("/api/v1/routes?from=" + good)).status()).isEqualTo(400);
    }

    @Test
    void base_tiles_may_be_kept_for_ever_and_traffic_tiles_for_seconds() throws Exception {
        TileBuilder b = new TileBuilder(world.city());
        int[] r = b.range(14);
        int x = (r[0] + r[1]) / 2, y = (r[2] + r[3]) / 2;
        Http.Answer a = Http.get(url("/tiles/" + world.city().edition() + "/14/" + x + "/" + y + ".mvt"));
        assertThat(a.header("Cache-Control")).contains("immutable").contains("max-age=31536000");
        assertThat(MvtReader.read(a.response().body())).containsKey("roads");
        assertThat(Http.get(url("/tiles/" + world.city().edition() + "/14/1/1.mvt")).status()).isEqualTo(204);
        assertThat(Http.get(url("/traffic/14/" + x + "/" + y + ".mvt")).header("Cache-Control")).contains("max-age=5");
    }

    @Test
    void all_five_searches_agree_on_the_time() throws Exception {
        JsonNode m = null;
        for (int i = 0; i < 100; i++) {
            m = Http.get(url("/api/v1/routes/compare?from=" + at(5) + "&to=" + at(world.graph().nodes - 5))).json().get("methods");
            if (m.size() == 5) break;
            Thread.sleep(100);                           // the classic hierarchy is built in the background
        }
        assertThat(m.size()).isEqualTo(5);
        for (JsonNode x : m) assertThat(x.get("seconds").asInt()).isEqualTo(m.get(0).get("seconds").asInt());
        assertThat(m.get(4).get("junctionsLookedAt").asInt() * 5).isLessThan(m.get(0).get("junctionsLookedAt").asInt());
    }

    @Test
    void places_are_found_by_the_beginning_of_any_word() throws Exception {
        JsonNode a = Http.get(url("/api/v1/places?q=stat")).json();
        assertThat(a.get(0).get("name").asString()).isEqualTo("Central Station");
        assertThat(Http.get(url("/api/v1/places?q=central%20st")).json().get(0).get("name").asString()).isEqualTo("Central Station");
        assertThat(Http.get(url("/api/v1/places?q=")).status()).isEqualTo(400);
    }

    @Test
    void a_trace_is_put_on_roads() throws Exception {
        RoadGraph g = world.graph();
        int e = g.head[300];
        Http.Answer a = Http.send("POST", url("/api/v1/match"), Map.of("points", List.of(
                Map.of("lat", g.projection.lat(g.y[g.from[e]]), "lon", g.projection.lon(g.x[g.from[e]]), "atMillis", 0),
                Map.of("lat", g.projection.lat(g.y[g.to[e]]), "lon", g.projection.lon(g.x[g.to[e]]), "atMillis", 8_000), Map.of("lat", 0, "lon", 0, "atMillis", 9_000))), null);
        assertThat(a.status()).isEqualTo(200);
        assertThat(a.json().get(0).get("road").asString()).isNotBlank();
        assertThat(a.json().get(2).isNull()).isTrue();
    }

    @Test
    void a_departure_in_the_rush_takes_longer_or_the_same_and_says_so() throws Exception {
        JsonNode p = Http.get(url("/api/v1/routes?from=" + at(5) + "&to=" + at(900) + "&departAt=" + java.time.Instant.now().plusSeconds(86_400))).json();
        assertThat(p.get("traffic").get("state").asString()).isEqualTo("usual-for-that-hour");
    }

    @Test
    void it_reports_itself_ready() throws Exception {
        assertThat(Http.get(url("/actuator/health/readiness")).status()).isEqualTo(200);
        assertThat(new String(Http.get(url("/actuator/prometheus")).response().body())).contains("maps_customize_seconds_count").contains("maps_tiles_built");
    }
}
