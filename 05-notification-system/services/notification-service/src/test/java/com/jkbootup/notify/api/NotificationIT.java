package com.jkbootup.notify.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jkbootup.notify.core.Channel;
import com.jkbootup.notify.delivery.ChannelProvider;
import com.jkbootup.notify.delivery.Dispatcher;
import com.jkbootup.notify.delivery.Store;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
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
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Real PostgreSQL through Testcontainers. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest(properties = {"notify.dispatcher-enabled=false", "notify.max-attempts=4", "notify.backoff-base=1s", "notify.backoff-cap=10s",
        "notify.simulate.email=false", "notify.lease=30s", "notify.rate-per-user-per-hour=5", "notify.batch-size=500"})
@AutoConfigureMockMvc
class NotificationIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");

    static { POSTGRES.start(); }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    /** A clock the test moves by hand, and an email provider whose behaviour the test scripts. */
    static final class MutableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T15:00:00Z"));      // 10:00 in New York
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return now.get(); }
        void advance(Duration d) { now.updateAndGet(i -> i.plus(d)); }
    }

    static final class ScriptedEmail implements ChannelProvider {
        final ConcurrentHashMap<String, AtomicInteger> sends = new ConcurrentHashMap<>();
        volatile int failRetryable;                 // fail this many sends with a retryable error, then succeed
        volatile boolean permanent;
        public String name() { return "scripted-email"; }
        public Channel channel() { return Channel.EMAIL; }
        public String send(Message m) {
            sends.computeIfAbsent(m.deliveryId(), k -> new AtomicInteger()).incrementAndGet();
            if (permanent) throw new PermanentException("mailbox does not exist");
            if (failRetryable-- > 0) throw new RetryableException("503 from provider");
            return "msg-" + m.deliveryId();
        }
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
        @Bean ScriptedEmail emailProvider() { return new ScriptedEmail(); }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MutableClock clock;
    @Autowired ScriptedEmail email;
    @Autowired Dispatcher dispatcher;
    @Autowired Store store;
    @Autowired JdbcClient db;

    @BeforeEach
    void reset() {
        email.failRetryable = 0;
        email.permanent = false;
        email.sends.clear();
    }

    private String newUser() { return "u-" + UUID.randomUUID(); }

    private void prefs(String user, String body) throws Exception {
        mvc.perform(put("/api/v1/users/" + user + "/preferences").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
    }

    private String fullUser() throws Exception {
        String u = newUser();
        prefs(u, "{\"email\":\"" + u + "@x.test\",\"phone\":\"+15550001\",\"pushToken\":\"tok-" + u + "\"}");
        return u;
    }

    private JsonNode send(String user, String key, String extra) throws Exception {
        var res = mvc.perform(post("/api/v1/notifications").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + user + "\",\"template\":\"order-shipped\",\"params\":{\"name\":\"Ann\",\"order_id\":\"A-1\"}" + extra + "}")).andReturn().getResponse();
        var tree = (tools.jackson.databind.node.ObjectNode) json.readTree(res.getContentAsString());
        tree.put("httpStatus", res.getStatus());
        return tree;
    }

    private static JsonNode delivery(JsonNode n, String channel) {
        for (JsonNode d : n.get("deliveries")) if (d.get("channel").asString().equals(channel)) return d;
        throw new AssertionError("no " + channel);
    }

    private JsonNode fetch(String id) throws Exception {
        return json.readTree(mvc.perform(get("/api/v1/notifications/" + id)).andReturn().getResponse().getContentAsString());
    }

    @Test
    void aNotificationFansOutToEveryChannelAndIsDelivered() throws Exception {
        String u = fullUser();
        JsonNode n = send(u, "key-" + UUID.randomUUID(), "");
        assertThat(n.get("httpStatus").asInt()).isEqualTo(202);
        assertThat(n.get("deliveries")).hasSize(3);
        assertThat(delivery(n, "EMAIL").get("status").asString()).isEqualTo("PENDING");

        assertThat(dispatcher.runOnce()).isGreaterThanOrEqualTo(3);
        JsonNode after = fetch(n.get("id").asString());
        for (String c : List.of("EMAIL", "SMS", "PUSH")) assertThat(delivery(after, c).get("status").asString()).as(c).isEqualTo("SENT");
        var body = db.sql("SELECT body FROM deliveries WHERE notification_id = :n::uuid AND channel = 'EMAIL'").param("n", n.get("id").asString()).query(String.class).single();
        assertThat(body).isEqualTo("<p>Hi Ann, your order <b>A-1</b> is on its way.</p>");
    }

    @Test
    void theSameIdempotencyKeyNeverSendsTwice() throws Exception {
        String u = fullUser(), key = "key-" + UUID.randomUUID();
        JsonNode first = send(u, key, "");
        JsonNode again = send(u, key, "");
        assertThat(again.get("httpStatus").asInt()).isEqualTo(200);
        assertThat(again.get("id").asString()).isEqualTo(first.get("id").asString());
        assertThat(again.get("replayed").asBoolean()).isTrue();
        assertThat(db.sql("SELECT count(*) FROM deliveries WHERE user_id = :u").param("u", u).query(Integer.class).single()).isEqualTo(3);
        JsonNode different = send(u, key, ",\"priority\":\"CRITICAL\"");
        assertThat(different.get("httpStatus").asInt()).isEqualTo(422);
        assertThat(different.get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void concurrentRequestsWithOneKeyProduceOneNotification() throws Exception {
        String u = fullUser(), key = "key-" + UUID.randomUUID();
        var ids = ConcurrentHashMap.<String>newKeySet();
        var start = new CountDownLatch(1);
        var threads = new java.util.ArrayList<Thread>();
        for (int i = 0; i < 8; i++) threads.add(Thread.ofVirtual().start(() -> {
            try { start.await(); ids.add(send(u, key, "").get("id").asString()); } catch (Exception e) { throw new RuntimeException(e); }
        }));
        start.countDown();
        for (Thread t : threads) t.join();
        assertThat(ids).hasSize(1);
        assertThat(db.sql("SELECT count(*) FROM deliveries WHERE user_id = :u").param("u", u).query(Integer.class).single()).isEqualTo(3);
    }

    @Test
    void preferencesSuppressDeliveriesAndSaySoWhy() throws Exception {
        String u = newUser();
        prefs(u, "{\"email\":\"a@x.test\",\"smsEnabled\":false,\"pushToken\":null,\"optedOut\":[]}");
        JsonNode n = send(u, "key-" + UUID.randomUUID(), "");
        assertThat(delivery(n, "EMAIL").get("status").asString()).isEqualTo("PENDING");
        assertThat(delivery(n, "SMS").get("reason").asString()).isEqualTo("CHANNEL_DISABLED");
        assertThat(delivery(n, "PUSH").get("reason").asString()).isEqualTo("NO_ADDRESS");

        prefs(u, "{\"email\":\"a@x.test\",\"optedOut\":[\"order-shipped\"]}");
        JsonNode out = send(u, "key-" + UUID.randomUUID(), "");
        assertThat(delivery(out, "EMAIL").get("reason").asString()).isEqualTo("OPTED_OUT");
        JsonNode critical = send(u, "key-" + UUID.randomUUID(), ",\"priority\":\"CRITICAL\",\"channels\":[\"email\"]");
        assertThat(critical.get("deliveries")).hasSize(1);
        assertThat(delivery(critical, "EMAIL").get("status").asString()).isEqualTo("PENDING");        // critical bypasses an opt-out
    }

    @Test
    void aUserIsRateLimitedPerChannelButCriticalIsNot() throws Exception {
        String u = fullUser();
        for (int i = 0; i < 5; i++) assertThat(delivery(send(u, "key-" + UUID.randomUUID(), ",\"channels\":[\"EMAIL\"]"), "EMAIL").get("status").asString()).isEqualTo("PENDING");
        assertThat(delivery(send(u, "key-" + UUID.randomUUID(), ",\"channels\":[\"EMAIL\"]"), "EMAIL").get("reason").asString()).isEqualTo("RATE_LIMITED");
        assertThat(delivery(send(u, "key-" + UUID.randomUUID(), ",\"priority\":\"CRITICAL\",\"channels\":[\"EMAIL\"]"), "EMAIL").get("status").asString()).isEqualTo("PENDING");
        clock.advance(Duration.ofMinutes(61));
        assertThat(delivery(send(u, "key-" + UUID.randomUUID(), ",\"channels\":[\"EMAIL\"]"), "EMAIL").get("status").asString()).isEqualTo("PENDING");   // the hour passed
    }

    @Test
    void quietHoursDeferNormalNotificationsUntilTheWindowEnds() throws Exception {
        String u = newUser();
        // 15:00Z is 10:00 in New York; make the window 09:00-12:00 local so "now" is inside it
        prefs(u, "{\"email\":\"q@x.test\",\"quietStart\":\"09:00\",\"quietEnd\":\"12:00\",\"timeZone\":\"America/New_York\"}");
        JsonNode normal = send(u, "key-" + UUID.randomUUID(), ",\"channels\":[\"EMAIL\"]");
        assertThat(delivery(normal, "EMAIL").get("nextAttemptAt").asString()).isEqualTo("2026-12-06T17:00:00Z");     // 12:00 local
        JsonNode critical = send(u, "key-" + UUID.randomUUID(), ",\"priority\":\"CRITICAL\",\"channels\":[\"EMAIL\"]");
        dispatcher.runOnce();
        assertThat(delivery(fetch(critical.get("id").asString()), "EMAIL").get("status").asString()).isEqualTo("SENT");
        assertThat(delivery(fetch(normal.get("id").asString()), "EMAIL").get("status").asString()).isEqualTo("PENDING");     // still waiting
        clock.advance(Duration.ofHours(2));
        dispatcher.runOnce();
        assertThat(delivery(fetch(normal.get("id").asString()), "EMAIL").get("status").asString()).isEqualTo("SENT");
    }

    @Test
    void retryableFailuresAreRetriedWithBackoffThenSucceed() throws Exception {
        String u = fullUser();
        email.failRetryable = 2;
        JsonNode n = send(u, "key-" + UUID.randomUUID(), ",\"channels\":[\"EMAIL\"]");
        String id = n.get("id").asString();
        dispatcher.runOnce();
        JsonNode d = delivery(fetch(id), "EMAIL");
        assertThat(d.get("status").asString()).isEqualTo("PENDING");
        assertThat(d.get("attempts").asInt()).isEqualTo(1);
        assertThat(Instant.parse(d.get("nextAttemptAt").asString())).isBetween(clock.instant(), clock.instant().plusSeconds(1));      // ceiling 1 s on attempt 1
        clock.advance(Duration.ofSeconds(2));
        dispatcher.runOnce();
        assertThat(delivery(fetch(id), "EMAIL").get("attempts").asInt()).isEqualTo(2);
        clock.advance(Duration.ofSeconds(3));                                                                                      // attempt 2 ceiling is 2 s
        dispatcher.runOnce();
        JsonNode done = delivery(fetch(id), "EMAIL");
        assertThat(done.get("status").asString()).isEqualTo("SENT");
        assertThat(done.get("attempts").asInt()).isEqualTo(3);
        assertThat(done.get("provider").asString()).isEqualTo("scripted-email");
    }

    @Test
    void aDeliveryThatKeepsFailingBecomesDeadAndCanBeRequeuedByAnOperator() throws Exception {
        String u = fullUser();
        email.failRetryable = 1000;
        JsonNode n = send(u, "key-" + UUID.randomUUID(), ",\"channels\":[\"EMAIL\"]");
        String id = n.get("id").asString();
        for (int i = 0; i < 4; i++) { dispatcher.runOnce(); clock.advance(Duration.ofSeconds(11)); }          // max-attempts is 4; cap is 10 s
        JsonNode dead = delivery(fetch(id), "EMAIL");
        assertThat(dead.get("status").asString()).isEqualTo("DEAD");
        assertThat(dead.get("attempts").asInt()).isEqualTo(4);
        assertThat(dead.get("reason").asString()).contains("gave up after 4 attempts");
        dispatcher.runOnce();
        assertThat(email.sends.get(dead.get("id").asString()).get()).isEqualTo(4);                              // no fifth send

        email.failRetryable = 0;
        mvc.perform(post("/api/v1/deliveries/" + dead.get("id").asString() + "/retry")).andExpect(status().isAccepted());
        dispatcher.runOnce();
        assertThat(delivery(fetch(id), "EMAIL").get("status").asString()).isEqualTo("SENT");
        mvc.perform(post("/api/v1/deliveries/" + dead.get("id").asString() + "/retry")).andExpect(status().isConflict());
    }

    @Test
    void aPermanentFailureIsNotRetried() throws Exception {
        String u = fullUser();
        email.permanent = true;
        JsonNode n = send(u, "key-" + UUID.randomUUID(), ",\"channels\":[\"EMAIL\"]");
        dispatcher.runOnce();
        clock.advance(Duration.ofMinutes(10));
        dispatcher.runOnce();
        JsonNode d = delivery(fetch(n.get("id").asString()), "EMAIL");
        assertThat(d.get("status").asString()).isEqualTo("FAILED");
        assertThat(d.get("attempts").asInt()).isEqualTo(1);
    }

    @Test
    void manyDispatchersNeverSendTheSameDeliveryTwice() throws Exception {
        for (int i = 0; i < 150; i++) {
            String u = fullUser();
            send(u, "key-" + UUID.randomUUID(), ",\"channels\":[\"EMAIL\"]");
        }
        var threads = new java.util.ArrayList<Thread>();
        for (int i = 0; i < 6; i++) threads.add(Thread.ofPlatform().start(() -> { for (int k = 0; k < 10; k++) dispatcher.runOnce(); }));
        for (Thread t : threads) t.join();
        assertThat(email.sends.values().stream().filter(c -> c.get() > 1).count()).as("deliveries sent more than once").isZero();
        assertThat(db.sql("SELECT count(*) FROM deliveries WHERE status = 'PENDING' AND channel = 'EMAIL'").query(Integer.class).single()).isZero();
    }

    @Test
    void aDeliveryOfACrashedWorkerIsTakenOverAfterItsLeaseExpires() throws Exception {
        String u = fullUser();
        JsonNode n = send(u, "key-" + UUID.randomUUID(), ",\"channels\":[\"EMAIL\"]");
        var claimed = store.claim(clock.instant(), clock.instant().plusSeconds(30), 1000);               // a worker claims everything due, then "dies"
        assertThat(claimed).isNotEmpty();
        assertThat(dispatcher.runOnce()).isZero();                                                       // lease still valid: nobody else touches it
        clock.advance(Duration.ofSeconds(31));
        dispatcher.runOnce();
        JsonNode d = delivery(fetch(n.get("id").asString()), "EMAIL");
        assertThat(d.get("status").asString()).isEqualTo("SENT");
        assertThat(d.get("attempts").asInt()).isEqualTo(2);
    }

    @Test
    void invalidRequestsAreRejectedWithStableCodes() throws Exception {
        String u = fullUser();
        mvc.perform(post("/api/v1/notifications").contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + u + "\",\"template\":\"order-shipped\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
        mvc.perform(post("/api/v1/notifications").header("Idempotency-Key", "key-" + UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + u + "\",\"template\":\"nope\"}")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("UNKNOWN_TEMPLATE"));
        mvc.perform(post("/api/v1/notifications").header("Idempotency-Key", "key-" + UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + u + "\",\"template\":\"order-shipped\",\"params\":{\"name\":\"x\"}}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MISSING_PARAM"));
        assertThat(db.sql("SELECT count(*) FROM notifications n WHERE user_id = :u").param("u", u).query(Integer.class).single()).isZero();     // rolled back: no half-created notification
        mvc.perform(post("/api/v1/notifications").header("Idempotency-Key", "key-" + UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + u + "\",\"template\":\"order-shipped\",\"channels\":[\"pigeon\"]}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CHANNEL"));
        mvc.perform(put("/api/v1/users/" + u + "/preferences").contentType(MediaType.APPLICATION_JSON).content("{\"quietStart\":\"22:00\"}")).andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/users/" + u + "/preferences").contentType(MediaType.APPLICATION_JSON).content("{\"timeZone\":\"Mars/Base\"}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/notifications/not-a-uuid")).andExpect(status().isNotFound());
    }
}
