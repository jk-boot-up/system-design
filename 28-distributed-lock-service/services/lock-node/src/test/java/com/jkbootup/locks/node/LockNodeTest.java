package com.jkbootup.locks.node;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/** Three complete nodes in this process: real sockets, real files, real time. */
@Timeout(180)
class LockNodeTest {
    private static final String S1 = "session-number-0001";
    private static final String S2 = "session-number-0002";

    @TempDir
    Path dir;
    private final Map<Integer, LockNode> nodes = new TreeMap<>();
    private final Map<Integer, InetSocketAddress> peers = new TreeMap<>();
    private final Http http = new Http(() -> nodes.values().stream().map(n -> "http://127.0.0.1:" + n.httpPort()).toList());

    @BeforeEach
    void start() throws IOException {
        System.setProperty("sun.net.httpserver.nodelay", "true");
        Log.quiet = true;
        List<ServerSocket> sockets = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            ServerSocket s = LockNode.listen(0);
            sockets.add(s);
            peers.put(i, InetSocketAddress.createUnresolved("127.0.0.1", s.getLocalPort()));
        }
        for (int i = 1; i <= 3; i++) start(i, sockets.get(i - 1));
    }

    private void start(int id, ServerSocket socket) throws IOException {
        NodeConfig c = new NodeConfig(id, peers, Map.of(), dir.resolve("node" + id), 0, 0, "a-secret-that-only-the-nodes-know-1",
                "test:" + Http.TOKEN + ":*,billing:billing-token-0001:billing/", 50, 300, 600, 200);
        LockNode n = new LockNode(c, socket, () -> { });
        n.start();
        nodes.put(id, n);
    }

    @AfterEach
    void stop() throws IOException {
        for (LockNode n : nodes.values()) n.close();
    }

    @Test
    void aLockIsTakenQueuedForAndPassedOn() throws Exception {
        http.open(S1, 10_000);
        http.open(S2, 10_000);
        long token = http.acquire(S1, 1, "jobs/nightly", 0).body().path("token").asLong();
        assertTrue(token > 0);
        Http.Answer busy = http.acquire(S2, 1, "jobs/nightly", 0);
        assertEquals(409, busy.status());
        assertEquals("lock-busy", busy.code());
        assertEquals(S1, busy.body().path("owner").asText());
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Http.Answer> waiting = pool.submit(() -> http.acquire(S2, 2, "jobs/nightly", 20_000));
            while (http.any("GET", "/v1/locks/jobs/nightly", null).body().path("waiting").asInt() == 0) Thread.sleep(20);
            assertTrue(http.release(S1, "jobs/nightly", token).body().path("released").asBoolean());
            assertEquals(token + 1, waiting.get().body().path("token").asLong());
        }
        assertFalse(http.release(S1, "jobs/nightly", token).body().path("released").asBoolean(), "a repeated release is harmless");
    }

    @Test
    void manyClientsNeverHoldALockTogether() throws Exception {
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        List<Long> tokens = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Void>> jobs = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                String s = "session-of-client-" + (100 + i);
                jobs.add(() -> {
                    http.open(s, 30_000);
                    for (int k = 1; k <= 8; k++) {
                        Http.Answer a = http.acquire(s, k, "one", 30_000);
                        assertEquals(200, a.status(), a.toString());
                        most.accumulateAndGet(inside.incrementAndGet(), Math::max);
                        synchronized (tokens) {
                            tokens.add(a.body().path("token").asLong());
                        }
                        inside.decrementAndGet();
                        http.release(s, "one", a.body().path("token").asLong());
                    }
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(jobs)) f.get();
        }
        assertEquals(1, most.get());
        assertEquals(96, tokens.size());
        assertEquals(tokens.stream().sorted().distinct().toList(), tokens, "tokens grow in the order in which the lock was held");
    }

    @Test
    void locksSurviveTheLossOfTheLeaderAndARestart() throws Exception {
        http.open(S1, 30_000);
        long token = http.acquire(S1, 1, "a", 0).body().path("token").asLong();
        String leader = http.leader();
        int id = nodes.entrySet().stream().filter(e -> leader.endsWith(":" + e.getValue().httpPort())).findFirst().orElseThrow().getKey();
        nodes.remove(id).close();
        assertEquals(token, http.acquire(S1, 1, "a", 0).body().path("token").asLong(), "the same request at the next leader");
        assertNotEquals(leader, http.leader());
        for (int i = 2; i <= 150; i++) http.open("session-to-fill-" + (1000 + i), 30_000);
        start(id, LockNode.listen(peers.get(id).getPort()));
        String back = "http://127.0.0.1:" + nodes.get(id).httpPort();
        for (int i = 0; i < 200; i++) {
            JsonNode view = http.send(back, Http.TOKEN, "GET", "/v1/locks/a?consistency=local", null).body();
            if (view.path("token").asLong() == token && http.send(back, null, "GET", "/v1/status", null).body().path("sessions").asInt() == 150) return;
            Thread.sleep(50);
        }
        throw new AssertionError("the restarted node did not catch up");
    }

    @Test
    void aLeaseThatIsNotRenewedEnds() throws Exception {
        http.open(S1, 2_000);
        http.acquire(S1, 1, "a", 0);
        http.open(S2, 10_000);
        long start = System.nanoTime();
        Http.Answer a = http.acquire(S2, 1, "a", 10_000);
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertEquals(200, a.status());
        assertTrue(ms > 1_200 && ms < 6_000, "took " + ms + " ms");
        assertEquals("session-gone", http.any("POST", "/v1/sessions/" + S1 + "/keepalive", null).code());
    }

    @Test
    void anyNodeServesWatches() throws Exception {
        String leader = http.leader();
        String follower = nodes.values().stream().map(n -> "http://127.0.0.1:" + n.httpPort()).filter(u -> !u.equals(leader)).findFirst().orElseThrow();
        HttpRequest r = HttpRequest.newBuilder(URI.create(follower + "/v1/watch?prefix=jobs/&after=0")).header("Authorization", "Bearer " + Http.TOKEN).build();
        HttpResponse<InputStream> stream = http.client.send(r, HttpResponse.BodyHandlers.ofInputStream());
        http.open(S1, 10_000);
        http.acquire(S1, 1, "other/x", 0);
        long token = http.acquire(S1, 2, "jobs/x", 0).body().path("token").asLong();
        http.release(S1, "jobs/x", token);
        List<String> seen = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(stream.body(), StandardCharsets.UTF_8))) {
            for (String line; seen.size() < 2 && (line = in.readLine()) != null; ) if (line.startsWith("data: ")) seen.add(line.substring(6));
        }
        assertTrue(seen.get(0).contains("\"granted\"") && seen.get(0).contains("jobs/x"), seen.toString());
        assertTrue(seen.get(1).contains("\"released\""), seen.toString());
    }

    @Test
    void badRequestsAreExplained() throws Exception {
        String leader = http.leader();
        assertEquals(401, http.send(leader, null, "GET", "/v1/locks", null).status());
        assertEquals(401, http.send(leader, "wrong-token-000000", "GET", "/v1/locks", null).status());
        assertEquals("bad-session-id", http.any("PUT", "/v1/sessions/short", "{}").code());
        assertEquals("bad-request", http.any("PUT", "/v1/sessions/" + S1, "{\"owner\":\"x\",\"ttlMs\":5}").code());
        assertEquals("bad-request", http.any("PUT", "/v1/sessions/" + S1, "not json").code());
        assertEquals("bad-lock-name", http.any("GET", "/v1/locks/a//b", null).code());
        assertEquals("not-found", http.any("POST", "/v1/locks/a/steal", "{\"session\":\"" + S1 + "\"}").code());
        assertEquals("session-gone", http.acquire(S1, 1, "a", 0).code());
        assertEquals("forbidden", http.send(leader, "billing-token-0001", "GET", "/v1/locks/payroll/x", null).code());
        assertEquals(200, http.send(leader, "billing-token-0001", "GET", "/v1/locks/billing/x", null).status());
        assertEquals(413, http.any("PUT", "/v1/sessions/" + S1, "{\"owner\":\"" + "x".repeat(20_000) + "\"}").status());
    }

    @Test
    void aFollowerNamesTheLeaderAndMetricsAreThere() throws Exception {
        String leader = http.leader();
        String follower = nodes.values().stream().map(n -> "http://127.0.0.1:" + n.httpPort()).filter(u -> !u.equals(leader)).findFirst().orElseThrow();
        Http.Answer a = http.send(follower, Http.TOKEN, "GET", "/v1/locks/a", null);
        assertEquals(421, a.status());
        assertTrue(a.body().path("leader").asInt() > 0);
        HttpResponse<String> m = http.client.send(HttpRequest.newBuilder(URI.create(leader + "/metrics")).build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(m.body().contains("locks_is_leader 1.0"));
        assertTrue(m.body().contains("locks_disk_sync_seconds_count"));
    }

    @Test
    void aStrangerCannotJoinTheConversationOfTheNodes() throws Exception {
        String leader = http.leader();
        long term = http.send(leader, null, "GET", "/v1/status", null).body().path("term").asLong();
        try (Socket s = new Socket("127.0.0.1", peers.get(1).getPort())) {
            s.setSoTimeout(3_000);
            assertEquals(16, s.getInputStream().readNBytes(16).length);
            byte[] lie = new byte[36 + 11];
            lie[3] = 2;                                             // "I am node 2", with a proof of zeros and a request behind it
            s.getOutputStream().write(lie);
            assertEquals(-1, s.getInputStream().read(), "the node hangs up");
        }
        assertEquals(term, http.send(leader, null, "GET", "/v1/status", null).body().path("term").asLong());
    }
}
