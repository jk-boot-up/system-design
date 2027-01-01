package com.jkbootup.proximity.friends;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.proximity.friends.core.Geo;
import com.jkbootup.proximity.friends.core.Position;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Two nodes of the service in one test, with real Redis and PostgreSQL between them. */
@Tag("containers")
@Timeout(120)
class FriendsIT {
    private static final double LAT = 48.2, LNG = 11.6;
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.4.8-alpine").withExposedPorts(6379);
    private static ConfigurableApplicationContext a, b;
    private static RedisClient client;
    private static RedisCommands<String, String> redis;

    private static ConfigurableApplicationContext node() { return node(1000); }

    private static ConfigurableApplicationContext node(int connections) {
        return new SpringApplicationBuilder(FriendsApplication.class).run("--server.port=0", "--friends.max-connections=" + connections, "--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
            "--spring.datasource.password=" + POSTGRES.getPassword(), "--friends.redis-uri=" + uri(), "--friends.token-secret=0123456789abcdef0123456789abcdef", "--friends.dev-tokens=true",
            "--friends.min-interval=1ms", "--friends.min-move-metres=0", "--friends.reconcile-interval=500ms", "--friends.hello-timeout=1s", "--logging.structured.format.console=");
    }

    private static String uri() { return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379); }

    @BeforeAll
    static void start() {
        POSTGRES.start();
        REDIS.start();
        a = node();
        b = node();
        client = RedisClient.create(uri());
        redis = client.connect().sync();
    }

    @AfterAll
    static void stop() {
        a.close();
        b.close();
        client.shutdown();
        REDIS.stop();
        POSTGRES.stop();
    }

    private static int port(ConfigurableApplicationContext c) { return ((ServletWebServerApplicationContext) c).getWebServer().getPort(); }

    private static String someone(String name) { return name + "-" + UUID.randomUUID().toString().substring(0, 8); }

    private static Hub hub(ConfigurableApplicationContext c) { return c.getBean(Hub.class); }

    private static Phone phone(ConfigurableApplicationContext c, String user) { return new Phone(port(c), c.getBean(Tokens.class).issue(user)); }

    private static void friends(String x, String y) {
        assertThat(hub(a).link(x, y)).isFalse();
        assertThat(hub(b).link(y, x)).isTrue();
    }

    @Test
    void aFriendOnAnotherNodeIsSeenComingAndGoingAndAStrangerIsNot() {
        String mara = someone("mara"), ilo = someone("ilo"), eve = someone("eve");
        friends(mara, ilo);
        hub(a).link(eve, mara);                                           // Eve asked, Mara never answered
        for (String u : new String[] {mara, ilo, eve}) hub(a).share(u, FriendStore.Mode.EXACT);
        try (Phone m = phone(a, mara); Phone i = phone(b, ilo); Phone e = phone(b, eve)) {
            i.at(LAT, LNG);
            e.at(LAT, LNG);
            m.at(LAT + 0.01, LNG);
            var seen = i.sees(mara, true);
            assertThat(seen.path("distanceMetres").asInt()).isEqualTo(1_110);
            m.sees(ilo, true);
            m.at(LAT + 1, LNG);
            i.sees(mara, false);
            assertThat(e.everHeardOf(mara)).isFalse();
            assertThat(m.everHeardOf(eve)).isFalse();
        }
    }

    @Test
    void whoConnectsLateSeesTheLatestPositionAtOnce() {
        String mara = someone("mara"), ilo = someone("ilo");
        friends(mara, ilo);
        hub(a).share(mara, FriendStore.Mode.EXACT);
        try (Phone m = phone(a, mara)) {
            m.at(LAT, LNG);
            await(() -> redis.hexists("loc:{" + mara + "}", "body"));
            try (Phone i = phone(b, ilo)) { i.at(LAT, LNG); i.sees(mara, true); }
        }
    }

    @Test
    void endingAFriendshipOnOneNodeHidesBothOnTheOther() {
        String mara = someone("mara"), ilo = someone("ilo");
        friends(mara, ilo);
        for (String u : new String[] {mara, ilo}) hub(a).share(u, FriendStore.Mode.EXACT);
        try (Phone m = phone(a, mara); Phone i = phone(b, ilo)) {
            m.at(LAT, LNG);
            i.at(LAT, LNG);
            m.sees(ilo, true);
            i.sees(mara, true);
            hub(a).unlink(mara, ilo);
            m.sees(ilo, false);
            i.sees(mara, false);
        }
    }

    @Test
    void anApproximatePositionLeavesTheNodeOnlySnapped() {
        String mara = someone("mara"), ilo = someone("ilo");
        friends(mara, ilo);
        hub(a).share(mara, FriendStore.Mode.APPROXIMATE);
        try (Phone m = phone(a, mara); Phone i = phone(b, ilo)) {
            i.at(LAT, LNG);
            m.at(48.2034567, 11.6012345);
            var seen = i.sees(mara, true);
            Geo.Spot snapped = Geo.snap(new Geo.Spot(48.2034567, 11.6012345), 1_000);
            assertThat(seen.path("lat").asDouble()).isEqualTo(snapped.lat());
            assertThat(seen.path("approximate").asBoolean()).isTrue();
            assertThat(redis.hget("loc:{" + mara + "}", "body")).doesNotContain("48.2034").doesNotContain("11.6012");
        }
    }

    @Test
    void sharingIsOffUntilSwitchedOnAndSwitchingItOffHidesAtOnce() {
        String mara = someone("mara"), ilo = someone("ilo");
        friends(mara, ilo);
        try (Phone m = phone(a, mara); Phone i = phone(b, ilo)) {
            i.at(LAT, LNG);
            m.at(LAT, LNG);
            assertThat(redis.exists("loc:{" + mara + "}")).isZero();
            hub(b).share(mara, FriendStore.Mode.EXACT);                   // changed on the other node than the one the phone is connected to
            await(() -> { m.at(LAT, LNG + Math.random() * 1e-3); return i.everHeardOf(mara); });
            hub(b).share(mara, FriendStore.Mode.OFF);
            i.sees(mara, false);
            assertThat(redis.hexists("loc:{" + mara + "}", "body")).isFalse();
        }
    }

    @Test
    void aNodeThatHasNotHeardOfTheNewSettingCannotPublishWithTheOldOne() {
        String mara = someone("mara");
        long old = hub(a).share(mara, FriendStore.Mode.EXACT).epoch();
        Bus bus = a.getBean(Bus.class);
        assertThat(bus.publish(new Position(mara, new Geo.Spot(LAT, LNG), 1_000, false), old)).isEqualTo(Bus.Outcome.PUBLISHED);
        assertThat(bus.publish(new Position(mara, new Geo.Spot(LAT, LNG), 999, false), old)).isEqualTo(Bus.Outcome.LATE);
        hub(b).share(mara, FriendStore.Mode.OFF);
        assertThat(bus.publish(new Position(mara, new Geo.Spot(LAT, LNG), 2_000, false), old)).isEqualTo(Bus.Outcome.OUTDATED_SETTING);
        assertThat(bus.latest(Set.of(mara))).isEmpty();
    }

    @Test
    void aPositionWhoseMessageWasLostIsFoundByTheReconciler() {
        String mara = someone("mara"), ilo = someone("ilo");
        friends(mara, ilo);
        try (Phone i = phone(b, ilo)) {
            i.at(LAT, LNG);
            // Written to the key without a message on the channel: exactly what a lost message leaves behind.
            redis.hset("loc:{" + mara + "}", "body", "{\"user\":\"" + mara + "\",\"lat\":" + LAT + ",\"lng\":" + LNG + ",\"at\":" + System.currentTimeMillis() + ",\"approximate\":false}");
            i.sees(mara, true);
            redis.del("loc:{" + mara + "}");                              // and a position that ran out, which no message announces either
            i.sees(mara, false);
        }
    }

    @Test
    void whileRedisIsFrozenThePhoneIsToldAndAfterwardsEverythingWorksAgain() throws Exception {
        String mara = someone("mara"), ilo = someone("ilo");
        friends(mara, ilo);
        for (String u : new String[] {mara, ilo}) hub(a).share(u, FriendStore.Mode.EXACT);
        try (Phone m = phone(a, mara); Phone i = phone(b, ilo)) {
            i.at(LAT, LNG);
            m.at(LAT, LNG);
            i.sees(mara, true);
            var docker = DockerClientFactory.instance().client();
            docker.pauseContainerCmd(REDIS.getContainerId()).exec();
            try {
                m.at(LAT + 0.001, LNG);
                m.hears(x -> x.path("state").asString("").equals("interrupted"));
            } finally {
                docker.unpauseContainerCmd(REDIS.getContainerId()).exec();
            }
            await(() -> { m.at(LAT + 0.02 + Math.random() * 1e-4, LNG); synchronized (i.heard) { return i.heard.stream().anyMatch(x -> x.path("distanceMetres").asInt() > 2_000); } });
            m.hears(x -> x.path("state").asString("").equals("live"));
        }
    }

    @Test
    void aStoppingNodeTellsThePhonesToConnectAgain() throws Exception {
        ConfigurableApplicationContext third = node();
        try (Phone p = phone(third, someone("mara"))) {
            third.close();
            assertThat(p.closed.get(10, TimeUnit.SECONDS)).isEqualTo(1012);
        }
    }

    /** What a phone gets to read before there is a connection. It offers compression, as browsers do. */
    private static String handshake(int port) throws Exception {
        try (var s = new java.net.Socket("localhost", port)) {
            s.setSoTimeout(5_000);
            s.getOutputStream().write(("GET /ws/friends HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\n"
                + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Extensions: permessage-deflate\r\n\r\n").getBytes());
            var head = new StringBuilder();
            for (int c; head.indexOf("\r\n\r\n") < 0 && (c = s.getInputStream().read()) >= 0; ) head.append((char) c);
            return head.toString();
        }
    }

    @Test
    void aFullNodeRefusesPhonesInsteadOfFallingOver() throws Exception {
        ConfigurableApplicationContext small = node(2);
        try (Phone first = phone(small, someone("mara"))) {
            Phone second = phone(small, someone("ilo"));
            assertThat(handshake(port(small))).startsWith("HTTP/1.1 503");
            second.close();
            await(() -> { try { return handshake(port(small)).startsWith("HTTP/1.1 101"); } catch (Exception e) { return false; } });
        } finally { small.close(); }
    }

    @Test
    void messagesAreNotCompressedAlthoughThePhoneOffersIt() throws Exception {
        assertThat(handshake(port(a))).startsWith("HTTP/1.1 101").doesNotContainIgnoringCase("Sec-WebSocket-Extensions");
    }

    @Test
    void strangersAndNonsenseAreShownTheDoor() throws Exception {
        try (Phone p = new Phone(port(a), null)) { p.say("{\"type\":\"hello\",\"token\":\"mara.1.x\"}"); assertThat(p.closed.get(5, TimeUnit.SECONDS)).isEqualTo(4401); }
        try (Phone p = new Phone(port(a), null)) { p.at(1, 1); assertThat(p.closed.get(5, TimeUnit.SECONDS)).isEqualTo(4401); }
        try (Phone silent = new Phone(port(a), null)) { assertThat(silent.closed.get(5, TimeUnit.SECONDS)).isEqualTo(4401); }
        for (String bad : new String[] {"not json", "{\"type\":\"position\",\"lat\":\"x\",\"lng\":1}", "{\"type\":\"position\",\"lat\":91,\"lng\":1}", "[]"})
            try (Phone p = phone(a, someone("mara"))) { p.say(bad); assertThat(p.closed.get(5, TimeUnit.SECONDS)).as(bad).isEqualTo(4400); }
    }

    @Test
    void whoGoesAwayLeavesNoSubscriptionBehind() {
        String mara = someone("mara"), ilo = someone("ilo");
        friends(mara, ilo);
        try (Phone p = phone(b, ilo)) { await(() -> redis.pubsubNumsub("loc:" + mara).get("loc:" + mara) == 1); }
        await(() -> redis.pubsubNumsub("loc:" + mara).get("loc:" + mara) == 0);
    }

    private static void await(java.util.function.BooleanSupplier until) {
        long end = System.nanoTime() + 15_000_000_000L;
        while (!until.getAsBoolean()) {
            assertThat(System.nanoTime()).as("not reached in time").isLessThan(end);
            try { Thread.sleep(30); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        }
    }
}
