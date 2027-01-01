package com.jkbootup.cache.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.cache.client.CacheClient;
import com.jkbootup.cache.client.LoadingCache;
import com.jkbootup.cache.node.CacheNode;
import com.jkbootup.cache.node.Membership;
import com.jkbootup.cache.node.Membership.Address;
import com.jkbootup.cache.node.NodeConfig;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The whole way: HTTP, the service, three real cache nodes in this process, and a real PostgreSQL. */
@Timeout(120)
@Tag("containers")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CatalogIT {
    private static final String PASSWORD = "a-password-for-the-tests", ADMIN = "an-admin-key-for-the-tests";
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");
    private static final List<Address> ADDRESSES = new ArrayList<>();
    private static final List<CacheNode> NODES = new ArrayList<>();

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient db;
    @Autowired
    LoadingCache cache;
    @Autowired
    CacheClient client;
    @Autowired
    ProductStore store;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void start(DynamicPropertyRegistry r) throws Exception {
        POSTGRES.start();
        for (int i = 1; i <= 3; i++)
            try (ServerSocket free = new ServerSocket(0)) {
                ADDRESSES.add(new Address("cache-" + i, "localhost", free.getLocalPort()));
            }
        for (Address a : ADDRESSES) NODES.add(node(a));
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("catalog.cache-seeds", () -> String.join(",", ADDRESSES.stream().map(a -> a.host() + ":" + a.port()).toList()));
        r.add("catalog.cache-password", () -> PASSWORD);
        r.add("catalog.admin-key", () -> ADMIN);
        r.add("catalog.demo-mode", () -> true);
        r.add("catalog.slow-query-millis", () -> 30);
        r.add("catalog.seed-products", () -> 1000);
    }

    private static CacheNode node(Address a) throws Exception {
        return new CacheNode(new NodeConfig(a.id(), a.host(), a.port(), 0, ADDRESSES, PASSWORD, 16 << 20, 4, "TINY_LFU", 2000, 500, 200,
                Membership.Settings.DEFAULT));
    }

    @AfterAll
    static void stop() {
        NODES.forEach(CacheNode::close);
        POSTGRES.stop();
    }

    @BeforeEach
    void wholeCluster() throws Exception {
        for (int i = 0; i < 300 && client.map().nodes().size() < 3; i++) Thread.sleep(50);
        assertThat(client.map().nodes()).hasSize(3);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> put(long id, String key, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/products/" + id)).header("X-Api-Key", key)
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String from(HttpResponse<?> r) {
        return r.headers().firstValue("X-Cache").orElse("?");
    }

    @Test
    void theDatabaseAnswersOnceThenTheCache() throws Exception {
        assertThat(from(get("/api/v1/products/1"))).isEqualTo("LOADED");
        HttpResponse<String> again = get("/api/v1/products/1");
        assertThat(from(again)).isEqualTo("HIT");
        assertThat(again.body()).contains("\"name\":\"Product 1\"");
    }

    @Test
    void aReaderSeesAChangeAtOnce() throws Exception {
        get("/api/v1/products/2");
        assertThat(put(2, ADMIN, "{\"name\":\"Renamed\",\"priceCents\":777}").body()).contains("\"version\":2");
        HttpResponse<String> r = get("/api/v1/products/2");
        assertThat(from(r)).isEqualTo("LOADED");
        assertThat(r.body()).contains("Renamed").contains("777");
    }

    @Test
    void theSameChangeTwiceIsOneChange() throws Exception {
        String body = "{\"name\":\"Once\",\"priceCents\":5}";
        assertThat(put(3, ADMIN, body).body()).contains("\"version\":2");
        assertThat(put(3, ADMIN, body).body()).contains("\"version\":2");
    }

    @Test
    void aProcessThatDiedBetweenCommitAndDeleteDoesNotLeaveAnOldValue() throws Exception {
        get("/api/v1/products/4");
        // what is in the database after the crash: the change and the note about it are committed, the delete was never sent
        db.sql("UPDATE products SET name = 'After the crash', version = 2 WHERE id = 4").update();
        store.rememberInvalidation(ProductService.key(4), java.time.Duration.ZERO);
        eventually(() -> get("/api/v1/products/4").body().contains("After the crash"));
        eventually(() -> store.pendingInvalidations() == 0);
    }

    @Test
    void aStampedeWithAndWithoutProtection() throws Exception {
        assertThat(loadsFor(5, "none")).isGreaterThan(5);
        assertThat(loadsFor(6, "full")).isEqualTo(1);
    }

    private long loadsFor(long id, String protection) throws Exception {
        long before = cache.counters.loads.sum();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 60; i++) calls.add(() -> get("/api/v1/products/" + id + "?protection=" + protection).statusCode());
            for (var f : pool.invokeAll(calls)) assertThat(f.get()).isEqualTo(200);
        }
        return cache.counters.loads.sum() - before;
    }

    @Test
    void whatDoesNotExistIsAskedForOnlyOnce() throws Exception {
        assertThat(get("/api/v1/products/999999").statusCode()).isEqualTo(404);
        HttpResponse<String> again = get("/api/v1/products/999999");
        assertThat(again.statusCode()).isEqualTo(404);
        assertThat(from(again)).isEqualTo("HIT");
        assertThat(again.headers().firstValue("Content-Type").orElse("")).contains("problem+json");
    }

    @Test
    void badRequestsAreRefusedWithAReason() throws Exception {
        assertThat(get("/api/v1/products/0").statusCode()).isEqualTo(400);
        assertThat(get("/api/v1/products/abc").statusCode()).isEqualTo(400);
        assertThat(get("/api/v1/products/1?protection=magic").statusCode()).isEqualTo(400);
        assertThat(put(1, "wrong", "{\"name\":\"x\",\"priceCents\":1}").statusCode()).isEqualTo(401);
        assertThat(put(1, ADMIN, "{\"name\":\"\",\"priceCents\":-1}").statusCode()).isEqualTo(400);
        assertThat(put(999999, ADMIN, "{\"name\":\"x\",\"priceCents\":1}").statusCode()).isEqualTo(404);
    }

    @Test
    void aChangeWhileANodeIsDownStillReachesTheCache() throws Exception {
        for (int i = 100; i < 160; i++) get("/api/v1/products/" + i);
        NODES.removeLast().close();
        for (int i = 100; i < 160; i++) assertThat(put(i, ADMIN, "{\"name\":\"Changed\",\"priceCents\":1}").statusCode()).isEqualTo(200);
        eventually(() -> store.pendingInvalidations() == 0);
        for (int i = 100; i < 160; i++) assertThat(get("/api/v1/products/" + i).body()).contains("Changed");
        NODES.add(node(ADDRESSES.getLast()));
    }

    private static void eventually(Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + 20_000_000_000L;
        while (!condition.call()) {
            if (System.nanoTime() > end) throw new AssertionError("did not become true in 20 seconds");
            Thread.sleep(50);
        }
    }
}
