package com.jkbootup.editor.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.editor.EditorApplication;
import com.jkbootup.editor.core.Id;
import com.jkbootup.editor.core.LocalEditor;
import com.jkbootup.editor.core.Op;
import com.jkbootup.editor.core.Replica;
import com.jkbootup.editor.core.Side;
import com.jkbootup.editor.core.Update;
import com.jkbootup.editor.session.Wire;
import com.jkbootup.editor.store.DocumentLoader;
import com.jkbootup.editor.store.DocumentStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Two whole servers in this process, real PostgreSQL and Redis, real WebSockets. */
@Tag("containers")
@Timeout(120)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EditorIT {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.4.8-alpine").withExposedPorts(6379);
    private static ConfigurableApplicationContext one;
    private static ConfigurableApplicationContext two;

    @BeforeAll
    static void start() {
        POSTGRES.start();
        REDIS.start();
        one = server("one");
        two = server("two");
    }

    private static ConfigurableApplicationContext server(String node, String... more) {
        return SpringApplication.run(EditorApplication.class, java.util.stream.Stream.concat(java.util.stream.Stream.of("--server.port=0", "--editor.node=" + node, "--editor.dev-tokens=true",
                "--editor.token-secret=a-secret-for-tests-a-secret-for-tests", "--editor.snapshot-every=50", "--editor.observe-every=500ms",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(), "--editor.redis-host=" + REDIS.getHost(), "--editor.redis-port=" + REDIS.getMappedPort(6379)),
                java.util.Arrays.stream(more)).toArray(String[]::new));
    }

    @AfterAll
    static void stop() {
        if (one != null) one.close();
        if (two != null) two.close();
        REDIS.stop();
        POSTGRES.stop();
    }

    private static String port(ConfigurableApplicationContext server) {
        return server.getEnvironment().getProperty("local.server.port");
    }

    private static HttpResponse<String> call(ConfigurableApplicationContext server, String method, String path, String token, String body, String... headers) throws Exception {
        HttpRequest.Builder r = HttpRequest.newBuilder(URI.create("http://localhost:" + port(server) + path)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) r.header("Authorization", "Bearer " + token);
        if (headers.length > 0) r.headers(headers);
        return HTTP.send(r.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String token(String user) throws Exception {
        return JSON.readTree(call(one, "POST", "/api/v1/dev/token", null, "{\"user\":\"" + user + "\"}").body()).get("token").asString();
    }

    private static String document(String token, String text) throws Exception {
        var r = call(one, "POST", "/api/v1/documents", token, JSON.createObjectNode().put("title", "Test").put("text", text).toString(), "Idempotency-Key", UUID.randomUUID().toString());
        assertThat(r.statusCode()).isEqualTo(201);
        return JSON.readTree(r.body()).get("id").asString();
    }

    private static void share(String owner, String doc, String user, String role) throws Exception {
        assertThat(call(one, "PUT", "/api/v1/documents/" + doc + "/members/" + user, owner, "{\"role\":\"" + role + "\"}").statusCode()).isEqualTo(204);
    }

    private static void eventually(BooleanSupplier condition) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waited too long").isLessThan(until);
            Thread.sleep(20);
        }
    }

    /** A small client: keeps a replica, sends one update at a time and sends it again when it has to. */
    private static final class Pen implements WebSocket.Listener {
        final String token;
        final String doc;
        final List<Update> unsent = new ArrayList<>();
        final List<JsonNode> got = new ArrayList<>();
        final StringBuilder part = new StringBuilder();
        LocalEditor editor;
        Replica replica = new Replica();
        WebSocket socket;
        long seq;
        int site;
        int closed;
        boolean welcomed;

        Pen(String token, String doc) {
            this.token = token;
            this.doc = doc;
        }

        Pen connect(ConfigurableApplicationContext server) throws Exception {
            synchronized (this) {
                welcomed = false;
                closed = 0;
            }
            socket = HTTP.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port(server) + "/ws"), this).get(10, TimeUnit.SECONDS);
            socket.sendText("{\"type\":\"hello\",\"token\":\"" + token + "\",\"doc\":\"" + doc + "\",\"seq\":" + seq + ",\"site\":" + site + "}", true).get();
            eventually(() -> welcomed || closed != 0);
            return this;
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            synchronized (this) {
                part.append(data);
                if (last) {
                    hear(JSON.readTree(part.toString()));
                    part.setLength(0);
                }
            }
            ws.request(1);
            return null;
        }

        @Override
        public synchronized CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            closed = code;
            return null;
        }

        private void hear(JsonNode m) {
            got.add(m);
            switch (m.get("type").asString()) {
                case "welcome" -> {
                    site = m.get("site").asInt();
                    if (m.has("snapshot") && seq == 0) {
                        for (JsonNode b : m.at("/snapshot/blocks")) {        // only plain first texts are used here
                            replica.receive(Update.of(b.get(1).asInt(), new Op.Insert(b.get(2).asInt(), new Id(b.get(3).asInt(), b.get(4).asInt()), Side.RIGHT, b.get(5).asString())));
                        }
                        seq = m.get("seq").asLong();
                    } else {
                        items(m.get("items"));
                    }
                    if (editor == null) editor = new LocalEditor(replica, site, () -> 0);
                    welcomed = true;
                    unsent.forEach(this::send);
                }
                case "updates" -> items(m.get("items"));
                case "stored" -> unsent.removeIf(u -> u.next() <= m.get("next").asInt());
                case "retry" -> unsent.forEach(this::send);
                default -> { }
            }
        }

        private void items(JsonNode items) {
            for (JsonNode i : items) {
                if (i.get("seq").asLong() <= seq) continue;
                assertThat(i.get("seq").asLong()).isEqualTo(seq + 1);
                seq++;
                int next;
                if (i.has("ops")) {
                    Update u = Wire.update(i);
                    replica.receive(u);
                    next = u.next();
                } else {
                    next = i.get("next").asInt();
                }
                if (i.get("site").asInt() == site) unsent.removeIf(u -> u.next() <= next);
            }
        }

        synchronized void edit(java.util.function.Function<LocalEditor, Update> f) {
            Update u = f.apply(editor);
            unsent.add(u);
            if (closed == 0 && !socket.isOutputClosed()) send(u);
        }

        private void send(Update u) {
            StringBuilder ops = new StringBuilder();
            u.ops().forEach(op -> ops.append(ops.isEmpty() ? "" : ",").append(Wire.op(op)));
            try {
                socket.sendText("{\"type\":\"update\",\"site\":" + u.site() + ",\"ops\":[" + ops + "]}", true).get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                closed = closed == 0 ? 1006 : closed;
            }
        }

        synchronized String text() {
            return replica.text();
        }

        synchronized boolean quiet() {
            return unsent.isEmpty();
        }

        synchronized boolean heard(String type, String part) {
            return got.stream().anyMatch(m -> m.get("type").asString().equals(type) && m.toString().contains(part));
        }
    }

    /** Every browser offers to compress. Compressing each small message made half of all garbage and stopped a server for up to a second. */
    @Test
    @Order(0)
    void theOfferToCompressIsDeclinedUnlessItIsSwitchedOn() throws Exception {
        try (var socket = new java.net.Socket("localhost", Integer.parseInt(port(one)))) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET /ws HTTP/1.1\r\nHost: localhost\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Version: 13\r\n"
                    + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Extensions: permessage-deflate; client_max_window_bits\r\n\r\n").getBytes());
            var in = new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream()));
            List<String> head = new ArrayList<>();
            for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) head.add(line.toLowerCase());
            assertThat(head.getFirst()).contains("101");
            assertThat(head).noneMatch(line -> line.startsWith("sec-websocket-extensions"));
        }
    }

    @Test
    @Order(1)
    void sixPensOnTwoServersEndWithTheSameTextAsTheDatabase() throws Exception {
        String ada = token("ada");
        String doc = document(ada, "The first line.\n");
        List<Pen> pens = new ArrayList<>();
        for (int i = 0; i < 6; i++) pens.add(new Pen(ada, doc).connect(i % 2 == 0 ? one : two));
        SplittableRandom r = new SplittableRandom(5);
        for (int i = 0; i < 600; i++) {
            pens.get(r.nextInt(6)).edit(e -> {
                int n = e.replica().doc().length();
                if (n > 20 && r.nextInt(4) == 0) return e.erase(r.nextInt(n - 3), 1 + r.nextInt(3));
                return e.type(r.nextInt(n + 1), "w" + r.nextInt(10));
            });
            if (i % 20 == 0) Thread.sleep(5);
        }
        eventually(() -> pens.stream().allMatch(Pen::quiet) && pens.stream().map(p -> p.seq).distinct().count() == 1);
        String text = call(two, "GET", "/api/v1/documents/" + doc + "/text", ada, null).body();
        for (Pen p : pens) assertThat(p.text()).isEqualTo(text);
        JsonNode s = JSON.readTree(call(one, "GET", "/api/v1/documents/" + doc + "/statistics", ada, null).body());
        assertThat(s.get("seq").asInt()).isEqualTo(601);
        assertThat(s.get("snapshotSeq").asInt()).isGreaterThanOrEqualTo(500);
        int kept = one.getBean(JdbcTemplate.class).queryForObject("SELECT count(*) FROM document_update WHERE document_id = ?::uuid", Integer.class, doc);
        assertThat(kept).isLessThan(250);
        pens.forEach(p -> p.socket.abort());
    }

    @Test
    @Order(2)
    void textTypedWithoutAConnectionIsMergedOnAnotherServer() throws Exception {
        String ada = token("ada");
        String doc = document(ada, "shopping: ");
        Pen train = new Pen(ada, doc).connect(one);
        Pen home = new Pen(ada, doc).connect(two);
        train.socket.sendClose(1000, "tunnel").get();
        eventually(() -> train.closed != 0 || train.socket.isOutputClosed());
        train.edit(e -> e.type(10, "milk"));
        train.edit(e -> e.type(14, " bread"));
        home.edit(e -> e.type(10, "eggs "));
        eventually(home::quiet);
        train.connect(two);
        eventually(() -> train.quiet() && home.text().length() == 25);
        assertThat(train.text()).isEqualTo(home.text());
        assertThat(home.text()).contains("milk bread").contains("eggs ");
    }

    @Test
    @Order(3)
    void whoIsHereAndWhereIsToldAcrossServers() throws Exception {
        String ada = token("ada");
        String doc = document(ada, "hello");
        share(ada, doc, "ben", "editor");
        Pen a = new Pen(ada, doc).connect(one);
        Pen b = new Pen(token("ben"), doc).connect(two);
        b.socket.sendText("{\"type\":\"presence\",\"anchor\":[1,2],\"head\":[1,2]}", true).get();
        eventually(() -> a.heard("presence", "\"user\":\"ben\",\"anchor\":[1,2]"));
        b.socket.sendClose(1000, "bye").get();
        eventually(() -> a.heard("presence", "\"gone\":[\"two-"));
    }

    @Test
    @Order(4)
    void rolesHoldForHttpAndForOpenEditors() throws Exception {
        String ada = token("ada");
        String eve = token("eve");
        String doc = document(ada, "secret");
        assertThat(call(one, "GET", "/api/v1/documents/" + doc + "/text", eve, null).statusCode()).isEqualTo(404);
        assertThat(new Pen(eve, doc).connect(one).closed).isEqualTo(4403);
        share(ada, doc, "eve", "viewer");
        Pen reader = new Pen(eve, doc).connect(two);
        assertThat(reader.text()).isEqualTo("secret");
        assertThat(reader.site).isZero();
        assertThat(call(one, "PUT", "/api/v1/documents/" + doc + "/members/mallory", eve, "{\"role\":\"editor\"}").statusCode()).isEqualTo(403);
        reader.socket.sendText("{\"type\":\"update\",\"site\":1,\"ops\":[[1,6,1,5,\"!\"]]}", true).get();
        eventually(() -> reader.heard("error", "read-only"));
        assertThat(call(one, "DELETE", "/api/v1/documents/" + doc + "/members/eve", ada, null).statusCode()).isEqualTo(204);
        eventually(() -> reader.closed == 4403);
    }

    @Test
    @Order(5)
    void creatingWithTheSameKeyGivesTheSameDocumentAndErrorsAreProblemDetails() throws Exception {
        String ada = token("ada");
        var a = call(one, "POST", "/api/v1/documents", ada, "{\"title\":\"Plan\"}", "Idempotency-Key", "k-1");
        var b = call(two, "POST", "/api/v1/documents", ada, "{\"title\":\"Plan\"}", "Idempotency-Key", "k-1");
        assertThat(a.statusCode()).isEqualTo(201);
        assertThat(b.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(b.body()).get("id")).isEqualTo(JSON.readTree(a.body()).get("id"));
        var bad = call(one, "POST", "/api/v1/documents", ada, "{\"title\":\"\"}", "Idempotency-Key", "k-2");
        assertThat(bad.statusCode()).isEqualTo(422);
        assertThat(bad.headers().firstValue("Content-Type")).contains("application/problem+json");
        assertThat(JSON.readTree(bad.body()).get("code").asString()).isEqualTo("bad-title");
        assertThat(call(one, "GET", "/api/v1/documents", "not.atoken", null).statusCode()).isEqualTo(401);
    }

    @Test
    @Order(6)
    void aConnectionWithoutAValidOpeningIsClosed() throws Exception {
        String ada = token("ada");
        String doc = document(ada, "x");
        assertThat(new Pen("no.token", doc).connect(one).closed).isEqualTo(4401);
        assertThat(new Pen(ada, "not-a-document").connect(one).closed).isEqualTo(4400);
        Pen p = new Pen(ada, doc).connect(one);
        p.socket.sendText("{\"type\":\"update\",\"site\":\"x\"}", true).get();
        eventually(() -> p.closed == 4400);
    }

    @Test
    @Order(6)
    void aFullServerSendsTheNextEditorElsewhere() throws Exception {
        String ada = token("ada");
        String doc = document(ada, "x");
        try (var small = server("small", "--editor.max-connections=2")) {
            Pen first = new Pen(ada, doc).connect(small);
            new Pen(ada, doc).connect(small);
            assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> new Pen(ada, doc).connect(small)))
                    .cause().isInstanceOfSatisfying(java.net.http.WebSocketHandshakeException.class, e -> assertThat(e.getResponse().statusCode()).isEqualTo(503));
            assertThat(new Pen(ada, doc).connect(one).welcomed).isTrue();
            first.edit(e -> e.type(1, "y"));
            eventually(first::quiet);           // those who are in go on
            first.socket.sendClose(1000, "").get();
            eventually(() -> {
                try {
                    return new Pen(ada, doc).connect(small).welcomed;
                } catch (Exception stillFull) {
                    return false;
                }
            });
        }
    }

    /** A connection's buffer is far smaller than the longest message that is allowed, so a page that is pasted arrives in parts. */
    @Test
    @Order(6)
    void aLongTextArrivesWholeAndAnEndlessOneIsRefused() throws Exception {
        String ada = token("ada");
        String doc = document(ada, "x");
        Pen p = new Pen(ada, doc).connect(one), other = new Pen(ada, doc).connect(two);
        String page = "Zwölf Boxkämpfer jagen Viktor, 中文 too. ".repeat(1_200);
        p.edit(e -> e.type(1, page));
        eventually(() -> p.quiet() && other.text().equals("x" + page));
        p.edit(e -> e.type(0, "short again "));
        eventually(() -> p.quiet() && other.text().equals("short again x" + page));
        p.socket.sendText("x".repeat(EditorSocket.MAX_MESSAGE_CHARS + 1), true);
        eventually(() -> p.closed == 1009);
    }

    @Test
    @Order(7)
    void aDamagedSnapshotIsReplacedByTheOlderOneAndTheLog() throws Exception {
        String ada = token("ada");
        String doc = document(ada, "start ");
        Pen p = new Pen(ada, doc).connect(one);
        for (int i = 0; i < 170; i++) {
            int n = i;
            p.edit(e -> e.type(6 + n, "x"));
            if (i % 10 == 0) eventually(p::quiet);
        }
        eventually(p::quiet);
        JdbcTemplate db = one.getBean(JdbcTemplate.class);
        db.update("UPDATE document_snapshot SET body = set_byte(body, 3, get_byte(body, 3) # 1) WHERE (document_id, seq) = (SELECT document_id, max(seq) FROM document_snapshot WHERE document_id = ?::uuid GROUP BY 1)", doc);
        DocumentLoader.Loaded l = DocumentLoader.load(two.getBean(DocumentStore.class), UUID.fromString(doc));
        assertThat(l.damagedSnapshots()).isEqualTo(1);
        assertThat(l.replica().text()).isEqualTo(p.text());
        assertThat(new Pen(ada, doc).connect(two).seq).isEqualTo(171);       // a new reader on the other server does not notice anything
    }

    @Test
    @Order(8)
    void editingGoesOnWhileRedisIsAway() throws Exception {
        String ada = token("ada");
        String doc = document(ada, "a");
        Pen a = new Pen(ada, doc).connect(one);
        Pen b = new Pen(ada, doc).connect(two);
        docker("pause", REDIS);
        try {
            a.edit(e -> e.type(1, "bc"));
            eventually(() -> b.text().equals("abc"));               // found by the regular look at the database
        } finally {
            docker("unpause", REDIS);
        }
    }

    @Test
    @Order(9)
    void typingDuringADatabaseOutageIsStoredAfterIt() throws Exception {
        String ada = token("ada");
        String doc = document(ada, "a");
        Pen a = new Pen(ada, doc).connect(one);
        docker("pause", POSTGRES);
        try {
            a.edit(e -> e.type(1, "b"));
            a.edit(e -> e.type(2, "c"));
            Thread.sleep(2_000);
            assertThat(a.quiet()).isFalse();
        } finally {
            docker("unpause", POSTGRES);
        }
        eventually(a::quiet);
        assertThat(call(two, "GET", "/api/v1/documents/" + doc + "/text", ada, null).body()).isEqualTo("abc");
        assertThat(a.text()).isEqualTo("abc");
    }

    @Test
    @Order(10)
    void aServerThatStopsSendsItsEditorsElsewhereAndNothingIsLost() throws Exception {
        String ada = token("ada");
        String doc = document(ada, "a");
        Pen a = new Pen(ada, doc).connect(two);
        a.edit(e -> e.type(1, "b"));
        two.close();
        eventually(() -> a.closed == 1012);
        a.edit(e -> e.type(2, "c"));
        a.connect(one);
        eventually(a::quiet);
        assertThat(call(one, "GET", "/api/v1/documents/" + doc + "/text", ada, null).body()).isEqualTo("abc");
    }

    private static void docker(String verb, org.testcontainers.containers.ContainerState container) {
        var docker = DockerClientFactory.instance().client();
        if (verb.equals("pause")) docker.pauseContainerCmd(container.getContainerId()).exec();
        else docker.unpauseContainerCmd(container.getContainerId()).exec();
    }
}
