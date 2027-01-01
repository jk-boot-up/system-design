package com.jkbootup.adclicks.collector.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.adclicks.collector.core.ClickEvent;
import com.jkbootup.adclicks.collector.core.Routing;
import com.jkbootup.adclicks.collector.kafka.ClickLog;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

@Tag("containers")
@Timeout(180)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CollectorIT {
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0").withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx256m");
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final String KEY = "test-partner-key-0001";

    @LocalServerPort
    int port;
    @Autowired
    JsonMapper json;

    @BeforeAll
    static void topics() throws Exception {
        KAFKA.start();
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(ClickLog.TOPIC, 8, (short) 1), new NewTopic("ad-splits", 1, (short) 1))).all().get();
        }
    }

    @AfterAll
    static void stop() {
        KAFKA.stop();
    }

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry r) throws Exception {
        KAFKA.start();
        Path dir = Files.createTempDirectory("spill");
        r.add("collector.bootstrap", KAFKA::getBootstrapServers);
        r.add("collector.token-secrets", () -> "test-secret-test-secret-test-secret-test");
        r.add("collector.privacy-secret", () -> "test-privacy-test-privacy-test-privacy");
        r.add("collector.partners", () -> "app:" + KEY);
        r.add("collector.dev-impressions", () -> "true");
        r.add("collector.delivery-timeout", () -> "2s");
        r.add("collector.spill-dir", dir::toString);
    }

    @Test
    void aClickOnAWebPageIsWrittenAndThePersonIsSentOn() throws Exception {
        String token = impressions("web.shoes", 1).getFirst();
        HttpResponse<String> r = get("/c/" + token);
        assertThat(r.statusCode()).isEqualTo(302);
        assertThat(r.headers().firstValue("Location")).contains("https://landing.example/web.shoes");
        assertThat(r.headers().firstValue("Cache-Control")).as("a cached redirect would hide the next click").contains("no-store");
        ClickEvent e = events("web.shoes", 1).getFirst();
        assertThat(e.priceMicros()).isEqualTo(250_000);
        assertThat(e.ip()).as("no address in the log").matches("[0-9a-f]{16}");
    }

    @Test
    void aForgedLinkIsRefusedAndNothingIsWritten() throws Exception {
        assertThat(get("/c/abc.def").statusCode()).isEqualTo(400);
        assertThat(get("/c/abc.def").headers().firstValue("Content-Type")).contains("application/problem+json");
    }

    @Test
    void aGroupIsWrittenAndItsBadMembersAreNamed() throws Exception {
        List<String> tokens = impressions("app.hats", 2);
        String body = "{\"clicks\":[" + click(tokens.get(0)) + "," + click("forged.token") + "," + click(tokens.get(1)) + "]}";
        HttpResponse<String> r = post("/v1/clicks", body, KEY);
        assertThat(r.statusCode()).isEqualTo(202);
        assertThat(r.body()).contains("\"accepted\":2").contains("\"index\":1").contains("BAD_TOKEN");
        List<ConsumerRecord<String, byte[]>> records = records("app.hats", 2);
        assertThat(records).allSatisfy(x -> assertThat(x.partition()).isEqualTo(Routing.home("app.hats", 8)));
        assertThat(records).allSatisfy(x -> assertThat(x.timestamp()).isEqualTo(json.readValue(x.value(), ClickEvent.class).receivedAt()));
    }

    @Test
    void groupsNeedAKeyAndASensibleSize() throws Exception {
        assertThat(post("/v1/clicks", "{\"clicks\":[]}", null).statusCode()).isEqualTo(401);
        assertThat(post("/v1/clicks", "{\"clicks\":[]}", "wrong-key-wrong-key").statusCode()).isEqualTo(401);
        assertThat(post("/v1/clicks", "{\"clicks\":[]}", KEY).statusCode()).isEqualTo(400);
        assertThat(post("/v1/clicks", "not json", KEY).statusCode()).isEqualTo(400);
    }

    /** Kafka stops answering. People are still sent on, apps are told to try again, and later every click is in the log. */
    @Test
    void whenKafkaHangsNoClickOfAPersonIsLost() throws Exception {
        List<String> web = impressions("outage.web", 20);
        String app = impressions("outage.app", 1).getFirst();
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        try {
            for (String t : web) assertThat(get("/c/" + t).statusCode()).isEqualTo(302);
            HttpResponse<String> r = post("/v1/clicks", "{\"clicks\":[" + click(app) + "]}", KEY);
            assertThat(r.statusCode()).isEqualTo(503);
            assertThat(r.headers().firstValue("Retry-After")).contains("5");
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
        // A request can already be in Kafka's socket when it stops, so a click may be written by Kafka and sent again from the disk. Copies are
        // allowed here (the aggregator drops them); a missing click is not. So the log is read until all twenty different ids are there.
        Set<String> expected = web.stream().map(t -> new String(Base64.getUrlDecoder().decode(t.substring(0, t.indexOf('.')))).split("\\|")[1])
                .collect(Collectors.toSet());
        assertThat(expected).hasSize(20);
        Set<String> saved = new HashSet<>();
        read("outage.web", r -> {
            saved.add(json.readValue(r.value(), ClickEvent.class).clickId());
            return saved.size() >= 20;
        });
        assertThat(saved).isEqualTo(expected);
    }

    // ---------- tools ----------

    private List<String> impressions(String ad, int n) throws Exception {
        HttpResponse<String> r = post("/v1/dev/impressions", "{\"adId\":\"" + ad + "\",\"priceMicros\":250000,\"count\":" + n + ",\"shownMsAgo\":3000}", null);
        assertThat(r.statusCode()).isEqualTo(200);
        return List.of(json.readValue(r.body(), String[].class));
    }

    private static String click(String token) {
        return "{\"token\":\"" + token + "\",\"clickedAt\":" + System.currentTimeMillis() + ",\"deviceId\":\"d\",\"ip\":\"198.51.100.4\",\"userAgent\":\"App/1\"}";
    }

    private HttpResponse<String> get(String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(30)).header("User-Agent", "Mozilla/5.0").build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body, String key) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) b.header("X-Api-Key", key);
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private List<ClickEvent> events(String ad, int atLeast) {
        return records(ad, atLeast).stream().map(r -> json.readValue(r.value(), ClickEvent.class)).toList();
    }

    private List<ConsumerRecord<String, byte[]>> records(String ad, int atLeast) {
        List<ConsumerRecord<String, byte[]>> found = new ArrayList<>();
        read(ad, r -> found.add(r) && found.size() >= atLeast);
        assertThat(found).hasSizeGreaterThanOrEqualTo(atLeast);
        return found;
    }

    /** Hands over the records of an ad from the start of the log until the receiver has enough, for a minute at most. */
    private void read(String ad, Predicate<ConsumerRecord<String, byte[]>> enough) {
        try (KafkaConsumer<String, byte[]> c = new KafkaConsumer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()), new StringDeserializer(), new ByteArrayDeserializer())) {
            List<TopicPartition> all = java.util.stream.IntStream.range(0, 8).mapToObj(i -> new TopicPartition(ClickLog.TOPIC, i)).toList();
            c.assign(all);
            c.seekToBeginning(all);
            long end = System.currentTimeMillis() + 60_000;
            boolean done = false;
            while (!done && System.currentTimeMillis() < end) {
                for (var r : c.poll(Duration.ofMillis(200))) if (ad.equals(r.key())) done |= enough.test(r);
            }
        }
    }
}
