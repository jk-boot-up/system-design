package com.jkbootup.auction.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.auction.core.Auction;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The service from the outside: real HTTP, real streams. */
class HttpIT extends Stack {
    final HttpClient http = HttpClient.newHttpClient();

    HttpResponse<String> send(String method, String path, String user, String key, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (user != null) b.header("Authorization", "Bearer " + token(user));
        if (key != null) b.header("Idempotency-Key", key);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    String token(String user) throws Exception {
        return json.readTree(send("POST", "/v1/dev/tokens", null, null, "{\"user\":\"" + user + "\"}").body()).get("token").asString();
    }

    @Test void aBidderSeesTheirOwnMaximumAndNobodyElseDoes() throws Exception {
        long id = json.readTree(send("POST", "/v1/auctions", "seller", key(), "{\"title\":\"Brass telescope\",\"startPrice\":5000,\"durationSeconds\":600}").body()).get("id").asLong();
        var placed = send("POST", "/v1/auctions/" + id + "/bids", "asha", key(), "{\"maxAmount\":12345}");
        assertThat(placed.statusCode()).isEqualTo(201);
        assertThat(placed.body()).doesNotContain("12345");
        JsonNode own = json.readTree(send("GET", "/v1/auctions/" + id, "asha", null, null).body());
        assertThat(own.get("yourMaximum").asLong()).isEqualTo(12345);
        for (String path : List.of("/v1/auctions/" + id, "/v1/auctions/" + id + "/bids", "/v1/auctions")) {
            assertThat(send("GET", path, null, null, null).body()).contains("Bidder ").doesNotContain("12345").doesNotContain("asha");
        }
        assertThat(send("GET", "/v1/auctions/" + id, "ben", null, null).body()).doesNotContain("12345");
    }

    @Test void refusalsAreProblemDetailsWithACode() throws Exception {
        long id = camera(Duration.ofMinutes(10)).id();
        String bids = "/v1/auctions/" + id + "/bids";
        var low = send("POST", bids, "asha", key(), "{\"maxAmount\":10}");
        assertThat(low.statusCode()).isEqualTo(409);
        assertThat(low.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(json.readTree(low.body()).get("code").asString()).isEqualTo("TOO_LOW");
        assertThat(json.readTree(low.body()).get("minimumBid").asLong()).isEqualTo(5000);
        assertThat(send("POST", bids, "seller", key(), "{\"maxAmount\":9000}").statusCode()).isEqualTo(403);
        assertThat(send("POST", bids, null, key(), "{\"maxAmount\":9000}").statusCode()).isEqualTo(401);
        assertThat(send("POST", bids, "asha", null, "{\"maxAmount\":9000}").statusCode()).isEqualTo(400);
        assertThat(send("POST", bids, "asha", "short", "{\"maxAmount\":9000}").statusCode()).isEqualTo(400);
        assertThat(send("POST", bids, "asha", key(), "{\"maxAmount\":-5}").statusCode()).isEqualTo(400);
        assertThat(send("POST", bids, "asha", key(), "{\"maxAmount\":9000,\"placedAt\":\"2026-01-01T00:00:00Z\"}").statusCode())
            .as("a time from the client is not accepted, not even ignored").isEqualTo(400);
        assertThat(send("GET", "/v1/auctions/999999", null, null, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", "/v1/auctions/999999/live", null, null, null).statusCode()).isEqualTo(404);
    }

    @Test void creatingTwiceWithOneKeyMakesOneAuctionAndOnlyTheSellerCancels() throws Exception {
        String key = key(), body = "{\"title\":\"Rug\",\"startPrice\":5000,\"durationSeconds\":600}";
        long one = json.readTree(send("POST", "/v1/auctions", "seller", key, body).body()).get("id").asLong();
        long two = json.readTree(send("POST", "/v1/auctions", "seller", key, body).body()).get("id").asLong();
        assertThat(one).isEqualTo(two);
        assertThat(send("POST", "/v1/auctions/" + one + "/cancel", "asha", null, null).statusCode()).isEqualTo(403);
        assertThat(send("POST", "/v1/auctions/" + one + "/cancel", "seller", null, null).body()).contains("CANCELLED");
        assertThat(send("POST", "/v1/auctions/" + one + "/bids", "asha", key(), "{\"maxAmount\":9000}").body()).contains("ENDED");
    }

    @Test void aViewerFollowsAnAuctionToItsEnd() throws Exception {
        Auction a = camera(Duration.ofMinutes(1));
        List<String> lines = new CopyOnWriteArrayList<>();
        Thread viewer = view(a.id(), lines);
        until(() -> count(lines, "event: price") == 1);
        bidding.place(a.id(), "asha", 90_00, key());
        until(() -> lines.contains("id: 1"));
        time.ahead = Duration.ofMinutes(2);
        endings.closeDue(10);
        viewer.join(5000);
        assertThat(viewer.isAlive()).as("the stream ends with the auction").isFalse();
        assertThat(lines).contains("event: clock", "event: ended").anyMatch(l -> l.contains("\"status\":\"SOLD\"")).noneMatch(l -> l.contains("asha") || l.contains("9000"));
    }

    @Test void whileRedisIsAwayBidsGoOnAndViewersAreServedByTheReRead() throws Exception {
        Auction a = camera(Duration.ofMinutes(10));
        List<String> lines = new CopyOnWriteArrayList<>();
        view(a.id(), lines);
        until(() -> lines.contains("id: 0"));
        REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            // A wait for Redis would slow down every bid, a busy computer only some. So the fastest of ten tells the two apart.
            long fastest = Long.MAX_VALUE;
            for (int i = 1; i <= 10; i++) {
                long began = System.nanoTime();
                assertThat(bidding.place(a.id(), i % 2 == 0 ? "ben" : "asha", 90_00 + i * 50_00, key()).seq()).isEqualTo(i);
                fastest = Math.min(fastest, System.nanoTime() - began);
            }
            assertThat(Duration.ofNanos(fastest)).as("a bid never waits for Redis").isLessThan(Duration.ofMillis(200));
            // A bid on another node, whose live message cannot arrive: written straight into the database.
            jdbc.sql("UPDATE auction SET seq = 11, price = price + 100 WHERE id = ?").param(a.id()).update();
            store.views(hub.watched()).forEach(hub::offer);                 // what the refresh job does every two seconds
            until(() -> lines.contains("id: 11"));
        } finally {
            REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
    }

    @Test void anUpdateFromAnotherNodeArrivesThroughRedis() throws Exception {
        Auction a = camera(Duration.ofMinutes(10));
        List<String> lines = new CopyOnWriteArrayList<>();
        view(a.id(), lines);
        until(() -> lines.contains("id: 0"));
        Auction moved = rules.place(a, "chen", 80_00, a.startsAt()).after();
        try (var otherNode = new com.jkbootup.auction.live.RedisLiveBus(properties.redisUri(), json)) {
            until(() -> { otherNode.publish(com.jkbootup.auction.core.AuctionView.of(moved)); return lines.contains("id: 1"); });
        }
    }

    @Test void healthAndMetricsAreThere() throws Exception {
        bidding.place(camera(Duration.ofMinutes(10)).id(), "asha", 90_00, key());
        assertThat(send("GET", "/actuator/health/readiness", null, null, null).body()).contains("UP");
        assertThat(send("GET", "/actuator/prometheus", null, null, null).body())
            .contains("auction_bid_time_seconds", "auction_bid_batch_size", "auction_live_viewers", "auction_outbox_oldest_age_seconds");
    }

    private Thread view(long id, List<String> lines) {
        return Thread.ofVirtual().start(() -> {
            try {
                var response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/auctions/" + id + "/live")).build(), HttpResponse.BodyHandlers.ofInputStream());
                try (var in = new BufferedReader(new InputStreamReader(response.body()))) { for (String l; (l = in.readLine()) != null; ) lines.add(l); }
            } catch (IOException | InterruptedException left) { /* the end of the test */ }
        });
    }

    private static long count(List<String> lines, String wanted) { return lines.stream().filter(wanted::equals).count(); }

    static void until(BooleanSupplier c) throws InterruptedException {
        for (int i = 0; i < 600 && !c.getAsBoolean(); i++) Thread.sleep(10);
        assertThat(c.getAsBoolean()).isTrue();
    }
}
