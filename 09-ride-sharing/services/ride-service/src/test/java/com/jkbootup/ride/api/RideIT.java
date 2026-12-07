package com.jkbootup.ride.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jkbootup.ride.service.DispatchService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Real PostgreSQL and Redis through Testcontainers. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest(properties = {"ride.token-secret=0123456789abcdef0123456789abcdef", "ride.dev-tokens=true", "ride.sweeper-enabled=false", "ride.offer-ttl=15s"})
@AutoConfigureMockMvc
class RideIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    static final class MutableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T10:00:00Z"));
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return now.get(); }
        void advance(Duration d) { now.updateAndGet(i -> i.plus(d)); }
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MutableClock clock;
    @Autowired DispatchService dispatch;
    @Autowired JdbcClient db;

    // Each test works in its own square of the map, so tests do not see each other's drivers: x selects a 1-degree column.
    private static int area = 0;

    private static synchronized double[] newArea() {
        area++;
        return new double[] {12.0 + (area % 30) * 0.5, 77.0 + (area / 30) * 0.5};      // 55 km apart: far beyond the 5 km search radius
    }

    private String user() { return "u" + UUID.randomUUID().toString().substring(0, 8); }

    private String token(String user) throws Exception {
        return json.readTree(mvc.perform(post("/api/v1/dev/token").contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + user + "\"}")).andReturn().getResponse().getContentAsString()).get("token").asString();
    }

    private void heartbeat(String token, double lat, double lon, boolean available) throws Exception {
        mvc.perform(put("/api/v1/drivers/me/location").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"lat\":" + lat + ",\"lon\":" + lon + ",\"available\":" + available + "}")).andExpect(status().isNoContent());
    }

    private record Resp(int status, JsonNode body) {}

    private Resp call(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b, String token) throws Exception {
        var r = mvc.perform(b.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
        return new Resp(r.getStatus(), r.getContentAsString().isEmpty() ? null : json.readTree(r.getContentAsString()));
    }

    private Resp ride(String riderToken, double[] a, double dLat, double dLon) throws Exception {
        return call(post("/api/v1/rides").content("{\"pickup\":{\"lat\":" + a[0] + ",\"lon\":" + a[1] + "},\"dropoff\":{\"lat\":" + (a[0] + dLat) + ",\"lon\":" + (a[1] + dLon) + "}}"), riderToken);
    }

    private Resp ride(String riderToken, double[] a) throws Exception { return ride(riderToken, a, 0.03, 0.03); }

    private JsonNode trip(String token, String id) throws Exception { return call(get("/api/v1/trips/" + id), token).body(); }

    private Resp offer(String driverToken) throws Exception { return call(get("/api/v1/drivers/me/offer"), driverToken); }

    // ---- tests
    @Test
    void aTripGoesFromRequestToCompletionWithTheNearestDriver() throws Exception {
        double[] a = newArea();
        String near = user(), far = user(), rider = user();
        String tn = token(near), tf = token(far), tr = token(rider);
        heartbeat(tn, a[0] + 0.002, a[1], true);                    // about 220 m away
        heartbeat(tf, a[0] + 0.02, a[1], true);                     // about 2.2 km away

        Resp requested = ride(tr, a);
        assertThat(requested.status()).isEqualTo(202);
        assertThat(requested.body().get("status").asString()).isEqualTo("OFFERED");
        assertThat(requested.body().get("driverId").asString()).isEqualTo(near);
        assertThat(requested.body().get("offerSecondsLeft").asInt()).isEqualTo(15);
        String id = requested.body().get("id").asString();
        assertThat(offer(tf).status()).isEqualTo(204);               // the far driver has no offer
        assertThat(offer(tn).body().get("id").asString()).isEqualTo(id);

        assertThat(call(post("/api/v1/trips/" + id + "/accept"), tn).body().get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(call(post("/api/v1/trips/" + id + "/start"), tn).body().get("status").asString()).isEqualTo("IN_PROGRESS");
        JsonNode done = call(post("/api/v1/trips/" + id + "/complete"), tn).body();
        assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(done.get("finalCents").asLong()).isEqualTo(done.get("estimateCents").asLong());
        assertThat(done.get("surge").asDouble()).isEqualTo(1.0);

        heartbeat(tn, a[0] + 0.002, a[1], true);                     // the driver is free again and can take the next trip
        Resp next = ride(token(user()), a);
        assertThat(next.body().get("driverId").asString()).isEqualTo(near);
    }

    @Test
    void aDeclinedOfferGoesToTheNextNearestDriverAndStrangersAreRefused() throws Exception {
        double[] a = newArea();
        String d1 = user(), d2 = user(), rider = user(), stranger = user();
        String t1 = token(d1), t2 = token(d2), tr = token(rider), ts = token(stranger);
        heartbeat(t1, a[0] + 0.001, a[1], true);
        heartbeat(t2, a[0] + 0.004, a[1], true);
        String id = ride(tr, a).body().get("id").asString();
        assertThat(trip(tr, id).get("driverId").asString()).isEqualTo(d1);

        assertThat(call(post("/api/v1/trips/" + id + "/accept"), t2).status()).isEqualTo(409);       // offered to d1, not d2
        assertThat(call(get("/api/v1/trips/" + id), ts).status()).isEqualTo(403);                    // not a participant
        assertThat(call(post("/api/v1/trips/" + id + "/decline"), t1).status()).isEqualTo(200);
        JsonNode after = trip(tr, id);
        assertThat(after.get("status").asString()).isEqualTo("OFFERED");
        assertThat(after.get("driverId").asString()).isEqualTo(d2);
        assertThat(call(post("/api/v1/trips/" + id + "/decline"), t2).status()).isEqualTo(200);      // nobody left
        assertThat(trip(tr, id).get("status").asString()).isEqualTo("NO_DRIVERS");
    }

    @Test
    void anUnansweredOfferExpiresAndMovesOn() throws Exception {
        double[] a = newArea();
        String d1 = user(), d2 = user(), rider = user();
        String t1 = token(d1), t2 = token(d2), tr = token(rider);
        heartbeat(t1, a[0] + 0.001, a[1], true);
        heartbeat(t2, a[0] + 0.004, a[1], true);
        String id = ride(tr, a).body().get("id").asString();
        clock.advance(Duration.ofSeconds(14));
        dispatch.sweep();                                                                              // (other tests leave offers behind, so assert on this trip, not on a count)
        assertThat(trip(tr, id).get("driverId").asString()).isEqualTo(d1);                             // not expired yet
        clock.advance(Duration.ofSeconds(2));
        assertThat(call(post("/api/v1/trips/" + id + "/accept"), t1).body().get("code").asString()).isEqualTo("OFFER_EXPIRED");   // too late even before the sweep
        dispatch.sweep();
        assertThat(trip(tr, id).get("driverId").asString()).isEqualTo(d2);
        heartbeat(t2, a[0] + 0.004, a[1], true);                                                       // keep d2 fresh while time passes
        clock.advance(Duration.ofSeconds(16));
        dispatch.sweep();
        assertThat(trip(tr, id).get("status").asString()).isEqualTo("NO_DRIVERS");
    }

    @Test
    void noDriverIsEverOnTwoActiveTripsEvenWhenManyRidersRequestAtOnce() throws Exception {
        double[] a = newArea();
        List<String> drivers = new ArrayList<>();
        for (int i = 0; i < 3; i++) { String d = user(); drivers.add(d); heartbeat(token(d), a[0] + 0.001 * (i + 1), a[1], true); }
        List<Thread> threads = new ArrayList<>();
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < 12; i++) tokens.add(token(user()));
        var results = java.util.Collections.synchronizedList(new ArrayList<String>());
        for (String t : tokens) threads.add(Thread.ofVirtual().start(() -> {
            try { results.add(ride(t, a).body().get("status").asString()); } catch (Exception e) { throw new RuntimeException(e); }
        }));
        for (Thread t : threads) t.join();
        assertThat(results.stream().filter(s -> s.equals("OFFERED")).count()).isEqualTo(3);
        assertThat(results.stream().filter(s -> s.equals("NO_DRIVERS")).count()).isEqualTo(9);
        for (String d : drivers) {
            assertThat(db.sql("SELECT count(*) FROM trips WHERE driver_id = :d AND status IN ('OFFERED','ACCEPTED','IN_PROGRESS')").param("d", d).query(Integer.class).single()).as(d).isEqualTo(1);
        }
    }

    @Test
    void staleBusyAndOfflineDriversAreNotOffered() throws Exception {
        double[] a = newArea();
        String stale = user(), busyFlag = user(), gone = user(), good = user(), rider = user();
        String ts = token(stale), tb = token(busyFlag), tg = token(gone), tgood = token(good);
        heartbeat(ts, a[0] + 0.001, a[1], true);
        clock.advance(Duration.ofSeconds(31));                                    // `stale` has not been heard from for 31 s
        heartbeat(tb, a[0] + 0.0011, a[1], false);                                // the app says it is not taking trips
        heartbeat(tg, a[0] + 0.0012, a[1], true);
        mvc.perform(delete("/api/v1/drivers/me/location").header("Authorization", "Bearer " + tg)).andExpect(status().isNoContent());
        heartbeat(tgood, a[0] + 0.01, a[1], true);                                // farther, but the only eligible one
        assertThat(ride(token(rider), a).body().get("driverId").asString()).isEqualTo(good);
    }

    @Test
    void aDriverOnATripCannotBeMadeAvailableByTheirOwnApp() throws Exception {
        double[] a = newArea();
        String d = user(), r1 = user(), r2 = user();
        String td = token(d);
        heartbeat(td, a[0] + 0.001, a[1], true);
        String id = ride(token(r1), a).body().get("id").asString();
        heartbeat(td, a[0] + 0.001, a[1], true);                                  // the app claims availability while an offer is pending
        assertThat(ride(token(r2), a).body().get("status").asString()).isEqualTo("NO_DRIVERS");
        assertThat(id).isNotEmpty();
    }

    @Test
    void cancellingFreesTheDriverButNotAfterThePickup() throws Exception {
        double[] a = newArea();
        String d = user(), r = user();
        String td = token(d), tr = token(r);
        heartbeat(td, a[0] + 0.001, a[1], true);
        String id = ride(tr, a).body().get("id").asString();
        call(post("/api/v1/trips/" + id + "/accept"), td);
        assertThat(call(post("/api/v1/trips/" + id + "/cancel"), tr).body().get("status").asString()).isEqualTo("CANCELLED");
        heartbeat(td, a[0] + 0.001, a[1], true);
        String second = ride(token(user()), a).body().get("id").asString();
        call(post("/api/v1/trips/" + second + "/accept"), td);
        call(post("/api/v1/trips/" + second + "/start"), td);
        assertThat(call(post("/api/v1/trips/" + second + "/cancel"), td).status()).isEqualTo(409);        // in progress
    }

    @Test
    void surgeRisesWhenOpenRequestsOutnumberDrivers() throws Exception {
        double[] a = newArea();
        String d = user();
        heartbeat(token(d), a[0] + 0.001, a[1], true);
        double first = ride(token(user()), a).body().get("surge").asDouble();         // 1 request, 1 driver
        double second = ride(token(user()), a).body().get("surge").asDouble();        // 2 open requests for 1 (now busy) driver: the busy one is not supply
        double third = ride(token(user()), a).body().get("surge").asDouble();
        assertThat(first).isEqualTo(1.0);
        assertThat(second).isGreaterThan(1.0);
        assertThat(third).isGreaterThanOrEqualTo(second).isLessThanOrEqualTo(3.0);
    }

    @Test
    void validationAndAccessControl() throws Exception {
        double[] a = newArea();
        String tr = token(user());
        assertThat(call(post("/api/v1/rides").content("{\"pickup\":{\"lat\":95,\"lon\":0},\"dropoff\":{\"lat\":0,\"lon\":0}}"), tr).body().get("code").asString()).isEqualTo("INVALID_COORDINATES");
        assertThat(call(post("/api/v1/rides").content("{\"pickup\":{\"lat\":1,\"lon\":1}}"), tr).body().get("code").asString()).isEqualTo("INVALID_COORDINATES");
        assertThat(ride(tr, a, 5.0, 5.0).body().get("code").asString()).isEqualTo("TRIP_TOO_LONG");
        assertThat(call(get("/api/v1/trips/not-a-uuid"), tr).status()).isEqualTo(404);
        mvc.perform(get("/api/v1/trips/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
        Resp first = ride(tr, a);                                                    // no drivers: NO_DRIVERS, which is terminal, so the rider may try again
        assertThat(first.body().get("status").asString()).isEqualTo("NO_DRIVERS");
        assertThat(ride(tr, a).status()).isEqualTo(202);
        String d = user();
        heartbeat(token(d), a[0], a[1], true);
        String rider2 = token(user());
        assertThat(ride(rider2, a).status()).isEqualTo(202);
        assertThat(ride(rider2, a).body().get("code").asString()).isEqualTo("ACTIVE_TRIP_EXISTS");
    }
}
