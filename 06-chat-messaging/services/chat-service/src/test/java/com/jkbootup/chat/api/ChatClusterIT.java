package com.jkbootup.chat.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.chat.ChatApplication;
import com.jkbootup.chat.realtime.Presence;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Two real chat nodes sharing PostgreSQL and Redis, real WebSocket clients. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
class ChatClusterIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);
    static final ObjectMapper JSON = new ObjectMapper();
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static final int[] PORTS = new int[2];
    static final ConfigurableApplicationContext[] NODES = new ConfigurableApplicationContext[2];

    @BeforeAll
    static void start() throws Exception {
        POSTGRES.start();
        REDIS.start();
        for (int i = 0; i < 2; i++) {
            try (var s = new ServerSocket(0)) { PORTS[i] = s.getLocalPort(); }
            NODES[i] = new SpringApplicationBuilder(ChatApplication.class).run("--server.port=" + PORTS[i], "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                    "--spring.datasource.username=" + POSTGRES.getUsername(), "--spring.datasource.password=" + POSTGRES.getPassword(),
                    "--spring.data.redis.host=" + REDIS.getHost(), "--spring.data.redis.port=" + REDIS.getMappedPort(6379),
                    "--chat.token-secret=0123456789abcdef0123456789abcdef", "--chat.dev-tokens=true", "--chat.presence-ttl=2s",
                    "--spring.main.banner-mode=off", "--logging.level.root=WARN");
        }
    }

    @AfterAll
    static void stop() {
        for (var n : NODES) if (n != null) n.close();
        REDIS.stop();
        POSTGRES.stop();
    }

    // ---- helpers
    static String base(int node) { return "http://localhost:" + PORTS[node]; }

    record Reply(int status, JsonNode body) {}

    static Reply call(int node, String method, String path, String token, String json) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(base(node) + path));
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (json != null) b.header("Content-Type", "application/json");
        var r = HTTP.send(b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(r.statusCode(), r.body().isEmpty() ? null : JSON.readTree(r.body()));
    }

    static String token(String user) throws Exception {
        return call(0, "POST", "/api/v1/dev/token", null, "{\"userId\":\"" + user + "\"}").body().get("token").asString();
    }

    static String user() { return "u" + UUID.randomUUID().toString().substring(0, 8); }

    static String conversation(int node, String creatorToken, String kind, String... others) throws Exception {
        var members = new StringBuilder();
        for (String o : others) members.append(members.length() == 0 ? "" : ",").append('"').append(o).append('"');
        Reply r = call(node, "POST", "/api/v1/conversations", creatorToken, "{\"kind\":\"" + kind + "\",\"title\":\"t\",\"members\":[" + members + "]}");
        assertThat(r.status()).isIn(200, 201);
        return r.body().get("id").asString();
    }

    /** A WebSocket client that records every frame it receives. */
    static final class Client implements WebSocket.Listener {
        final List<JsonNode> frames = new CopyOnWriteArrayList<>();
        final StringBuilder partial = new StringBuilder();
        final CountDownLatch closed = new CountDownLatch(1);
        WebSocket socket;

        static Client connect(int node, String token) throws Exception {
            var c = new Client();
            c.socket = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + PORTS[node] + "/ws?token=" + token), c).get();
            return c;
        }

        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                try { frames.add(JSON.readTree(partial.toString())); } catch (RuntimeException e) { throw new IllegalStateException(e); }
                partial.setLength(0);
            }
            ws.request(1);
            return null;
        }

        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) { closed.countDown(); return null; }

        void send(String json) { socket.sendText(json, true).join(); }

        JsonNode await(Predicate<JsonNode> p) throws InterruptedException {
            for (int i = 0; i < 100; i++) {
                for (JsonNode f : frames) if (p.test(f)) return f;
                Thread.sleep(50);
            }
            throw new AssertionError("no matching frame within 5 s; got " + frames);
        }

        JsonNode awaitType(String type) throws InterruptedException { return await(f -> f.path("type").asString("").equals(type)); }

        void close() { socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").join(); }
    }

    static String send(String conv, String clientMsgId, String body) {
        return "{\"type\":\"send\",\"conversationId\":\"" + conv + "\",\"clientMsgId\":\"" + clientMsgId + "\",\"body\":\"" + body + "\"}";
    }

    // ---- tests
    @Test
    void aMessageReachesTheOtherUserOnAnotherNodeAndIsAcknowledged() throws Exception {
        String alice = user(), bob = user();
        String ta = token(alice), tb = token(bob);
        String conv = conversation(0, ta, "DIRECT", bob);
        var a = Client.connect(0, ta);
        var b = Client.connect(1, tb);                                                        // a different node
        a.send(send(conv, "m1", "hello bob"));
        JsonNode ack = a.awaitType("ack");
        assertThat(ack.get("seq").asLong()).isEqualTo(1);
        assertThat(ack.get("clientMsgId").asString()).isEqualTo("m1");
        JsonNode got = b.awaitType("message");
        assertThat(got.get("body").asString()).isEqualTo("hello bob");
        assertThat(got.get("senderId").asString()).isEqualTo(alice);
        assertThat(got.get("seq").asLong()).isEqualTo(1);
        a.awaitType("message");                                                               // the sender's own devices receive it too
        a.close(); b.close();
    }

    @Test
    void messagesFromManyConcurrentSendersGetAGapFreeOrder() throws Exception {
        List<String> users = new ArrayList<>();
        for (int i = 0; i < 4; i++) users.add(user());
        String owner = token(users.get(0));
        String conv = conversation(0, owner, "GROUP", users.get(1), users.get(2), users.get(3));
        var threads = new ArrayList<Thread>();
        for (int u = 0; u < 4; u++) {
            String tok = token(users.get(u));
            int node = u % 2;
            for (int k = 0; k < 10; k++) {
                String id = "c" + u + "-" + k;
                threads.add(Thread.ofVirtual().start(() -> {
                    try { assertThat(call(node, "POST", "/api/v1/conversations/" + conv + "/messages", tok, "{\"clientMsgId\":\"" + id + "\",\"body\":\"x\"}").status()).isEqualTo(201); }
                    catch (Exception e) { throw new RuntimeException(e); }
                }));
            }
        }
        for (Thread t : threads) t.join();
        JsonNode all = call(1, "GET", "/api/v1/conversations/" + conv + "/messages?limit=100", owner, null).body().get("messages");
        assertThat(all).hasSize(40);
        for (int i = 0; i < 40; i++) assertThat(all.get(i).get("seq").asLong()).isEqualTo(i + 1);
        assertThat(all.valueStream().map(m -> m.get("clientMsgId").asString()).distinct().count()).isEqualTo(40);
    }

    @Test
    void aRetriedSendIsStoredAndDeliveredOnce() throws Exception {
        String alice = user(), bob = user();
        String ta = token(alice), tb = token(bob);
        String conv = conversation(0, ta, "DIRECT", bob);
        var b = Client.connect(1, tb);
        var a = Client.connect(0, ta);
        a.send(send(conv, "same", "once"));
        a.send(send(conv, "same", "once"));                                                   // the client did not see the ack and retried
        a.await(f -> f.path("type").asString("").equals("ack") && f.path("duplicate").asBoolean());
        Thread.sleep(300);
        assertThat(b.frames.stream().filter(f -> f.path("type").asString("").equals("message")).count()).isEqualTo(1);
        assertThat(call(0, "GET", "/api/v1/conversations/" + conv + "/messages", ta, null).body().get("messages")).hasSize(1);
        a.close(); b.close();
    }

    @Test
    void anOfflineUserCatchesUpAndReadReceiptsFlowBack() throws Exception {
        String alice = user(), carol = user();
        String ta = token(alice), tc = token(carol);
        String conv = conversation(0, ta, "DIRECT", carol);
        var a = Client.connect(0, ta);
        for (int i = 1; i <= 3; i++) a.send(send(conv, "m" + i, "while you were away " + i));
        a.await(f -> f.path("type").asString("").equals("ack") && f.path("seq").asLong() == 3);

        JsonNode summary = call(1, "GET", "/api/v1/conversations", tc, null).body().get(0);
        assertThat(summary.get("unread").asLong()).isEqualTo(3);
        JsonNode missed = call(1, "GET", "/api/v1/conversations/" + conv + "/messages?afterSeq=1", tc, null).body().get("messages");
        assertThat(missed).hasSize(2);
        assertThat(missed.get(0).get("seq").asLong()).isEqualTo(2);

        var c = Client.connect(1, tc);
        c.send("{\"type\":\"read\",\"conversationId\":\"" + conv + "\",\"seq\":3}");
        JsonNode receipt = a.awaitType("receipt");
        assertThat(receipt.get("userId").asString()).isEqualTo(carol);
        assertThat(receipt.get("readSeq").asLong()).isEqualTo(3);
        assertThat(call(1, "GET", "/api/v1/conversations", tc, null).body().get(0).get("unread").asLong()).isZero();
        assertThat(call(1, "POST", "/api/v1/conversations/" + conv + "/read", tc, "{\"seq\":1}").body().get("readSeq").asLong()).isEqualTo(3);   // never moves back
        a.close(); c.close();
    }

    @Test
    void presenceFollowsConnectionsAndSurvivesNoCleanupWhenANodeDies() throws Exception {
        String alice = user(), bob = user();
        String ta = token(alice), tb = token(bob);
        var b = Client.connect(1, tb);
        for (int i = 0; i < 40 && !call(0, "GET", "/api/v1/presence?userIds=" + bob, ta, null).body().get(bob).asBoolean(); i++) Thread.sleep(50);   // registration finishes just after the handshake
        assertThat(call(0, "GET", "/api/v1/presence?userIds=" + bob + "," + alice, ta, null).body().get(bob).asBoolean()).isTrue();       // seen from the other node
        assertThat(call(0, "GET", "/api/v1/presence?userIds=" + alice, ta, null).body().get(alice).asBoolean()).isFalse();
        b.close();
        Thread.sleep(200);
        assertThat(call(0, "GET", "/api/v1/presence?userIds=" + bob, ta, null).body().get(bob).asBoolean()).isFalse();

        // a node that dies cannot say goodbye: its users expire after the TTL (2 s here)
        String ghost = user();
        NODES[0].getBean(Presence.class).heartbeat(ghost, "dead-connection");
        assertThat(call(0, "GET", "/api/v1/presence?userIds=" + ghost, ta, null).body().get(ghost).asBoolean()).isTrue();
        Thread.sleep(2500);
        assertThat(call(0, "GET", "/api/v1/presence?userIds=" + ghost, ta, null).body().get(ghost).asBoolean()).isFalse();
    }

    @Test
    void typingIndicatorsAreDeliveredButNeverStored() throws Exception {
        String alice = user(), bob = user();
        String ta = token(alice), tb = token(bob);
        String conv = conversation(0, ta, "DIRECT", bob);
        var a = Client.connect(0, ta);
        var b = Client.connect(1, tb);
        a.send("{\"type\":\"typing\",\"conversationId\":\"" + conv + "\"}");
        assertThat(b.awaitType("typing").get("userId").asString()).isEqualTo(alice);
        assertThat(call(0, "GET", "/api/v1/conversations/" + conv + "/messages", ta, null).body().get("messages")).isEmpty();
        a.close(); b.close();
    }

    @Test
    void accessControl() throws Exception {
        String alice = user(), bob = user(), mallory = user();
        String ta = token(alice), tm = token(mallory);
        String conv = conversation(0, ta, "DIRECT", bob);
        // no / bad token
        assertThat(call(0, "GET", "/api/v1/conversations", null, null).status()).isEqualTo(401);
        assertThat(call(0, "GET", "/api/v1/conversations", "garbage", null).status()).isEqualTo(401);
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> Client.connect(0, "garbage"));
        // not a member
        assertThat(call(0, "GET", "/api/v1/conversations/" + conv + "/messages", tm, null).status()).isEqualTo(403);
        assertThat(call(0, "POST", "/api/v1/conversations/" + conv + "/messages", tm, "{\"clientMsgId\":\"x1\",\"body\":\"hi\"}").status()).isEqualTo(403);
        var m = Client.connect(1, tm);
        m.send(send(conv, "x2", "let me in"));
        assertThat(m.awaitType("error").get("code").asString()).isEqualTo("NOT_A_MEMBER");
        m.close();
        // validation
        assertThat(call(0, "POST", "/api/v1/conversations/" + conv + "/messages", ta, "{\"clientMsgId\":\"y1\",\"body\":\"" + "x".repeat(4001) + "\"}").body().get("code").asString()).isEqualTo("MESSAGE_TOO_LONG");
        assertThat(call(0, "POST", "/api/v1/conversations/" + conv + "/messages", ta, "{\"body\":\"hi\"}").body().get("code").asString()).isEqualTo("INVALID_CLIENT_MSG_ID");
        assertThat(call(0, "GET", "/api/v1/conversations/not-a-uuid/messages", ta, null).status()).isEqualTo(404);
        assertThat(call(0, "POST", "/api/v1/conversations", ta, "{\"kind\":\"DIRECT\",\"members\":[\"a\",\"b\"]}").status()).isEqualTo(400);
        // a direct conversation between the same pair is the same conversation
        assertThat(conversation(1, token(bob), "DIRECT", alice)).isEqualTo(conv);
    }

    @Test
    void aFloodingClientIsToldToSlowDown() throws Exception {
        String alice = user(), bob = user();
        String ta = token(alice);
        String conv = conversation(0, ta, "DIRECT", bob);
        var a = Client.connect(0, ta);
        for (int i = 0; i < 150; i++) a.send(send(conv, "f" + i, "spam"));
        assertThat(a.await(f -> f.path("code").asString("").equals("RATE_LIMITED")).get("clientMsgId").asString()).startsWith("f");
        a.close();
    }

    @Test
    void invalidFramesGetErrorsNotDisconnects() throws Exception {
        String alice = user();
        var a = Client.connect(0, token(alice));
        a.send("this is not json");
        assertThat(a.await(f -> f.path("code").asString("").equals("INVALID_FRAME")).path("type").asString()).isEqualTo("error");
        a.send("{\"type\":\"dance\"}");
        assertThat(a.await(f -> f.path("code").asString("").equals("UNKNOWN_FRAME"))).isNotNull();
        a.send("{\"type\":\"ping\"}");
        assertThat(a.awaitType("pong")).isNotNull();
        a.close();
    }
}
