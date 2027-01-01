package com.jkbootup.search.root;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.search.SearchApplication;
import com.jkbootup.search.core.index.PageDoc;
import com.jkbootup.search.store.PageLog;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Builder, three leaves and a root as real programs that talk over HTTP, with a real PostgreSQL. Shard 0 has two copies, shard 1 has one. */
@Tag("containers")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Timeout(120)
class SearchClusterIT {
    private static final String INTERNAL = "internal-token-for-tests", ADMIN = "admin-token-for-tests";
    private static final int PAGES = 1500;
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:18.7-alpine");
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir static Path dir;
    private static String dbUrl;                                  // kept, because a stopped container no longer tells it
    private static int leaf0a, leaf0b, leaf1, rootPort;
    private static ConfigurableApplicationContext a, b, c, root;

    @BeforeAll static void start() throws Exception {
        DB.start();
        dbUrl = DB.getJdbcUrl();
        leaf0a = freePort(); leaf0b = freePort(); leaf1 = freePort(); rootPort = freePort();
        run("builder", 0, "spring.flyway.enabled=true", "spring.main.web-application-type=none", "search.builder.pages=" + PAGES).close();
        a = leaf(0, leaf0a, "a"); b = leaf(0, leaf0b, "b"); c = leaf(1, leaf1, "c");
        root = run("root", rootPort, "search.root.deadline=1500ms", "search.faults=true", "search.root.warm-up=500ms",
                "search.root.replicas=http://localhost:" + leaf0a + "|http://localhost:" + leaf0b + ",http://localhost:" + leaf1);
        for (int p : new int[] {leaf0a, leaf0b, leaf1, rootPort}) until(() -> get(p, "/actuator/health/readiness").statusCode() == 200);
    }

    @AfterAll static void stop() {
        for (ConfigurableApplicationContext x : new ConfigurableApplicationContext[] {root, a, b, c}) if (x != null) x.close();
        DB.stop();
    }

    private static ConfigurableApplicationContext leaf(int shard, int port, String name) {
        return run("leaf", port, "search.leaf.shard=" + shard, "search.leaf.directory=" + dir.resolve(name), "search.faults=true", "search.leaf.refresh=200ms", "search.leaf.poll=50ms", "search.leaf.warm-up=300ms");
    }

    private static ConfigurableApplicationContext run(String role, int port, String... more) {
        List<String> args = new ArrayList<>(List.of("search.role=" + role, "server.port=" + port, "search.internal-token=" + INTERNAL, "search.admin-token=" + ADMIN, "spring.jmx.enabled=false",
                "spring.datasource.url=" + dbUrl, "spring.datasource.username=" + DB.getUsername(), "spring.datasource.password=" + DB.getPassword()));
        args.addAll(List.of(more));
        return new SpringApplicationBuilder(SearchApplication.class).run(args.stream().map(x -> "--" + x).toArray(String[]::new));
    }

    private static int freePort() throws IOException { try (ServerSocket s = new ServerSocket(0)) { return s.getLocalPort(); } }

    private static void until(BooleanSupplier ok) {
        long end = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!ok.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("waited 30 seconds in vain");
            try { Thread.sleep(50); } catch (InterruptedException e) { throw new AssertionError(e); }
        }
    }

    private static HttpResponse<String> send(HttpRequest.Builder r) {
        try { return HTTP.send(r.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString()); }
        catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        catch (InterruptedException e) { throw new AssertionError(e); }
    }

    private static HttpResponse<String> get(int port, String path) { return send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))); }

    private static JsonNode search(String q) { return search(q, "&cache=false"); }

    private static JsonNode search(String q, String more) {
        HttpResponse<String> r = get(rootPort, "/v1/search?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8) + more);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return JSON.readTree(r.body());
    }

    private static HttpResponse<String> put(String url, String title, String body, long crawledAt, String token) {
        return send(HttpRequest.newBuilder(URI.create("http://localhost:" + rootPort + "/v1/pages")).header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(new RootController.PageBody(url, title, body, List.of(), crawledAt)))));
    }

    private static void fault(int port, long delayMs, double probability) {
        assertThat(send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/fault")).header("X-Internal-Token", INTERNAL).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"delayMs\":" + delayMs + ",\"probability\":" + probability + "}"))).statusCode()).isEqualTo(204);
    }

    @Test @Order(1) void findsPagesOfBothShardsWithMarkedSnippets() {
        JsonNode r = search("lantern wick");
        assertThat(r.get("partial").asBoolean()).isFalse();
        assertThat(r.get("shardsAnswered").asInt()).isEqualTo(2);
        assertThat(r.get("results").size()).isEqualTo(10);
        assertThat(r.get("results").get(0).get("snippet").asString()).contains("<em>");
        List<Integer> shards = new ArrayList<>();
        for (JsonNode x : r.get("results")) shards.add(PageDoc.shardOf(PageDoc.pageId(x.get("url").asString()), 2));
        assertThat(shards).contains(0, 1);
        assertThat(r.get("results").get(0).get("linkScore").asDouble()).isPositive();
    }

    @Test @Order(2) void correctsAWordThatNobodyUses() {
        JsonNode r = search("telescpoe");
        assertThat(r.get("searchedFor").asString()).isEqualTo("telescope");
        assertThat(r.get("results").size()).isPositive();
    }

    /** Leaves that restart can get each other's address. Here the root knows the leaf of shard 1 as a copy of shard 0. */
    @Test @Order(3) void aLeafOfAnotherShardRefusesAndItsPagesAreNotCountedTwice() throws Exception {
        int port = freePort();
        try (ConfigurableApplicationContext confused = run("root", port, "search.root.deadline=1500ms", "search.faults=true", "search.root.warm-up=300ms",
                "search.root.replicas=http://localhost:" + leaf1 + "|http://localhost:" + leaf0a + ",http://localhost:" + leaf1)) {
            long right = search("lantern wick").get("matched").asLong();
            for (int i = 0; i < 10; i++) {
                JsonNode r = JSON.readTree(get(port, "/v1/search?q=lantern+wick&cache=false").body());
                assertThat(r.get("partial").asBoolean()).isFalse();
                assertThat(r.get("matched").asLong()).isEqualTo(right);
            }
            assertThat(send(HttpRequest.newBuilder(URI.create("http://localhost:" + leaf1 + "/internal/status")).header("X-Internal-Token", INTERNAL).header("X-Shard", "0")).statusCode()).isEqualTo(421);
        }
    }

    @Test @Order(3) void relaxesTheQueryWhenNoPageHasAllWords() {
        String url = "https://relax.test/a";
        put(url, "Zanzibarite", "zanzibarite stone", 10, ADMIN);
        until(() -> search("zanzibarite").get("matched").asInt() == 1);
        JsonNode r = search("zanzibarite violin crevasse");
        assertThat(r.get("relaxed").asBoolean()).isTrue();
        assertThat(r.get("results").size()).isPositive();
    }

    @Test @Order(4) void aNewCrawlReplacesTheOldPageAndAnOldOneIsIgnored() {
        String url = "https://fresh.test/news";
        assertThat(put(url, "News", "quokka sighted", 100, ADMIN).statusCode()).isEqualTo(201);
        until(() -> search("quokka").get("matched").asInt() == 1);
        assertThat(put(url, "News", "wombat sighted", 200, ADMIN).body()).contains("UPDATED");
        until(() -> search("wombat").get("matched").asInt() == 1);
        assertThat(search("quokka sighted", "&cache=false&mode=all").get("matched").asInt()).isLessThanOrEqualTo(1);
        assertThat(put(url, "News", "quokka again", 150, ADMIN).body()).contains("UNCHANGED");
        assertThat(put(url, "News", "wombat sighted", 200, ADMIN).body()).contains("UNCHANGED");
        assertThat(send(HttpRequest.newBuilder(URI.create("http://localhost:" + rootPort + "/v1/pages?crawledAt=300&url=" + url)).header("Authorization", "Bearer " + ADMIN).DELETE()).body()).contains("DELETED");
        until(() -> search("wombat").get("matched").asInt() == 0);
    }

    @Test @Order(5) void refusesWrongInputAndStrangers() {
        assertThat(put("https://x.test/", "", "b", 1, "wrong").statusCode()).isEqualTo(401);
        assertThat(put("javascript:alert(1)", "", "b", 1, ADMIN).statusCode()).isEqualTo(400);
        assertThat(get(rootPort, "/v1/search?q=%20").statusCode()).isEqualTo(400);
        assertThat(get(rootPort, "/v1/search?q=a&size=1000").headers().firstValue("content-type").orElse("")).startsWith("application/problem+json");
        assertThat(get(leaf0a, "/internal/status").statusCode()).isEqualTo(401);
        assertThat(get(rootPort, "/v1/status").statusCode()).isEqualTo(401);
    }

    @Test @Order(6) void equalQueriesAreAnsweredFromTheCache() {
        search("violin bow", "");
        JsonNode r = search("bow violins", "");
        assertThat(r.get("cached").asBoolean()).isTrue();
    }

    @Test @Order(7) void aStalledCopyIsOvertakenByAHedge() {
        for (int i = 0; i < 60; i++) search("harbour crane");     // the root learns what is normal
        int waited = 0, hedges = 0;
        // The root calls the copy that has been quicker, and nobody knows which that is. So each copy stalls in its turn: one of them is the one in use.
        for (int stalled : new int[] {leaf0a, leaf0b}) {
            fault(stalled, 1000, 1);
            for (int i = 0; i < 15; i++) { JsonNode r = search("harbour crane tide"); if (r.get("tookMs").asDouble() >= 900) waited++; hedges += r.get("work").get("hedges").asInt(); assertThat(r.get("partial").asBoolean()).isFalse(); }
            fault(stalled, 0, 0);
        }
        // Second calls have a budget. On a busy computer it can be empty just now: then one search waits, and after it the root avoids the slow copy.
        assertThat(waited).as("searches of 30 that waited for the stalled copy").isLessThanOrEqualTo(2);
        assertThat(hedges).isPositive();
    }

    /** Writers in parallel: a reader that follows by number must never step over a change that was committed late. */
    @Test @Order(8) void theLogNeverHidesALateCommit() throws Exception {
        PageLog log = root.getBean(PageLog.class);
        long from = log.head(0);
        AtomicBoolean done = new AtomicBoolean();
        List<Long> seen = new ArrayList<>();
        Thread reader = Thread.ofPlatform().start(() -> {
            long at = from;
            while (true) {
                boolean last = done.get();
                for (PageLog.Change ch : log.after(0, at, 50)) { seen.add(ch.pageId()); at = ch.sequence(); }
                if (last) return;
            }
        });
        List<Long> written = java.util.Collections.synchronizedList(new ArrayList<>());
        List<Thread> writers = new ArrayList<>();
        for (int w = 0; w < 6; w++) {
            int me = w;
            writers.add(Thread.ofPlatform().start(() -> { for (int i = 0; i < 60; i++) { PageDoc d = PageDoc.of("https://race.test/" + me + "/" + i, "", "race", 1); if (log.put(d, new long[0], 2).shard() == 0) written.add(d.pageId()); } }));
        }
        for (Thread t : writers) t.join();
        done.set(true);
        reader.join();
        assertThat(seen).containsExactlyInAnyOrderElementsOf(written);
    }

    @Test @Order(9) void theLossOfOneCopyIsNotNoticed() {
        a.close();
        for (int i = 0; i < 10; i++) assertThat(search("coffee roast").get("partial").asBoolean()).isFalse();
    }

    @Test @Order(10) void theLossOfAWholeShardGivesHalfAnAnswerAndSaysSo() {
        c.close();
        JsonNode r = search("coffee bean", "");
        assertThat(r.get("partial").asBoolean()).isTrue();
        assertThat(r.get("shardsAnswered").asInt()).isEqualTo(1);
        assertThat(r.get("results").size()).isPositive();
        assertThat(search("coffee bean", "").get("cached").asBoolean()).as("half an answer is not kept").isFalse();
    }

    @Test @Order(11) void aCopyThatWasAwayCatchesUpFromTheLog() {
        put("https://away.test/1", "", "numbat arrived", 5, ADMIN);
        put("https://away.test/2", "", "numbat arrived again", 5, ADMIN);
        a = leaf(0, leaf0a, "a"); c = leaf(1, leaf1, "c");
        until(() -> search("numbat").get("matched").asInt() == 2);
        assertThat(search("numbat").get("partial").asBoolean()).isFalse();
    }

    @Test @Order(12) void searchingGoesOnWithoutTheDatabase() {
        DB.stop();
        assertThat(search("glacier moraine").get("partial").asBoolean()).isFalse();
        assertThat(put("https://late.test/", "", "text", 5, ADMIN).statusCode()).isEqualTo(503);
        b.close();
        b = leaf(0, leaf0b, "b");                                 // starts from its files alone
        until(() -> get(leaf0b, "/actuator/health/readiness").statusCode() == 200);
        assertThat(search("glacier moraine").get("results").size()).isPositive();
    }
}
