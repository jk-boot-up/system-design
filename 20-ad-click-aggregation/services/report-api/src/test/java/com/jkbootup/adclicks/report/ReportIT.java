package com.jkbootup.adclicks.report;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs on the real schema: the migration file of the aggregator, which owns the tables. */
@Tag("containers")
@Timeout(180)
@SpringBootTest
@AutoConfigureMockMvc
class ReportIT {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");
    private static final String ACME = "acme-key-acme-key-1", OPERATOR = "operator-key-operator";
    private static final String HOUR = "from=2026-01-31T10:00:00Z&to=2026-01-31T11:00:00Z";

    @Autowired
    MockMvc http;
    @Autowired
    JdbcClient db;

    @BeforeAll
    static void schema() throws Exception {
        POSTGRES.start();
        String sql = Files.readString(Path.of("../click-aggregator/src/main/resources/db/migration/V1__click_counts.sql"));
        try (var c = POSTGRES.createConnection(""); var s = c.createStatement()) {
            s.execute(sql);
        }
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry r) {
        POSTGRES.start();
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("report.keys", () -> "acme:" + ACME + ",*:" + OPERATOR);
        r.add("report.partitions", () -> "2");
    }

    @BeforeEach
    void data() {
        db.sql("TRUNCATE click_minute, click_rejected_minute, partition_progress, replay_run, replay_minute, replay_rejected_minute, published_minute RESTART IDENTITY").update();
        db.sql("""
                INSERT INTO click_minute VALUES ('acme.shoes', '2026-01-31T10:00Z', 0, 5, 500), ('acme.shoes', '2026-01-31T10:00Z', 1, 7, 700),
                  ('acme.shoes', '2026-01-31T10:01Z', 0, 3, 300), ('globex.anvil', '2026-01-31T10:00Z', 1, 90, 9000)""").update();
        db.sql("INSERT INTO click_rejected_minute VALUES ('acme.shoes', '2026-01-31T10:00Z', 0, 'LATE', 2), ('acme.shoes', '2026-01-31T10:00Z', 0, 'DUPLICATE', 4)").update();
        watermarks("2026-01-31T10:01:30Z", "2026-01-31T12:00:00Z");
    }

    private void watermarks(String... times) {
        db.sql("DELETE FROM partition_progress").update();
        for (int i = 0; i < times.length; i++) {
            db.sql("INSERT INTO partition_progress (source_partition, watermark_ms) VALUES (?, ?)").params(i, java.time.Instant.parse(times[i]).toEpochMilli()).update();
        }
    }

    private void publishedReplay() {
        db.sql("INSERT INTO replay_run (range_start, range_end, status, reason) VALUES ('2026-01-31T10:00Z', '2026-01-31T10:01Z', 'PUBLISHED', 'test')").update();
        db.sql("INSERT INTO replay_minute VALUES (1, 'acme.shoes', '2026-01-31T10:00Z', 14, 1400), (1, 'globex.anvil', '2026-01-31T10:00Z', 90, 9000)").update();
        db.sql("INSERT INTO published_minute VALUES ('2026-01-31T10:00Z', 1)").update();
    }

    private ResultActions ask(String path, String key) throws Exception {
        return http.perform(get(path).header("X-Api-Key", key));
    }

    @Test
    void theRowsOfASplitAdAreAddedAndFinalMinutesAreMarked() throws Exception {
        ask("/v1/ads/acme.shoes/clicks?" + HOUR, ACME).andExpect(status().isOk()).andExpect(jsonPath("$.points", hasSize(2)))
                .andExpect(jsonPath("$.points[*].clicks", contains(12, 3))).andExpect(jsonPath("$.points[*].isFinal", contains(true, false)))
                .andExpect(jsonPath("$.finalUpTo").value("2026-01-31T10:01:00Z"));
    }

    @Test
    void whileOnePartitionWasNeverReadNothingIsFinal() throws Exception {
        watermarks("2026-01-31T12:00:00Z");
        ask("/v1/ads/acme.shoes/clicks?" + HOUR, ACME).andExpect(jsonPath("$.points[*].isFinal", contains(false, false)));
        ask("/v1/ads/acme.shoes/bill?" + HOUR, ACME).andExpect(status().isConflict());
    }

    @Test
    void thereIsNoBillBeforeTheRangeIsFinal() throws Exception {
        ask("/v1/ads/acme.shoes/bill?from=2026-01-31T10:00:00Z&to=2026-01-31T10:02:00Z", ACME).andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json")).andExpect(jsonPath("$.finalUpTo").value("2026-01-31T10:01:00Z"));
        ask("/v1/ads/acme.shoes/bill?from=2026-01-31T10:00:00Z&to=2026-01-31T10:01:00Z", ACME).andExpect(status().isOk())
                .andExpect(jsonPath("$.clicks").value(12)).andExpect(jsonPath("$.spendMicros").value(1200));
    }

    @Test
    void aPublishedReplayReplacesTheStreamForItsMinutesOnly() throws Exception {
        publishedReplay();
        ask("/v1/ads/acme.shoes/clicks?" + HOUR, ACME).andExpect(jsonPath("$.points[*].clicks", contains(14, 3)))
                .andExpect(jsonPath("$.points[*].source", contains("REPLAY", "STREAM")));
        ask("/v1/ads/acme.shoes/clicks?" + HOUR + "&step=hour", ACME).andExpect(jsonPath("$.points[*].clicks", contains(17)))
                .andExpect(jsonPath("$.points[*].source", contains("MIXED")));
        ask("/v1/ads/acme.shoes/rejections?" + HOUR, ACME).andExpect(jsonPath("$.clicks").value(0));
        ask("/v1/replays/1/differences", OPERATOR).andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].difference").value(2));
    }

    @Test
    void anAdvertiserFindsNothingOfOthersAndNothingForOperators() throws Exception {
        ask("/v1/ads/globex.anvil/clicks?" + HOUR, ACME).andExpect(status().isNotFound());
        ask("/v1/replays", ACME).andExpect(status().isNotFound());
        ask("/v1/top?" + HOUR, ACME).andExpect(jsonPath("$[*].adId", contains("acme.shoes")));
        ask("/v1/top?" + HOUR, OPERATOR).andExpect(jsonPath("$[*].adId", contains("globex.anvil", "acme.shoes")));
        ask("/v1/freshness", ACME).andExpect(status().isOk()).andExpect(jsonPath("$.partitions", hasSize(0)));
        ask("/v1/freshness", OPERATOR).andExpect(jsonPath("$.partitions", hasSize(2)));
    }

    @Test
    void rejectedClicksAreExplained() throws Exception {
        ask("/v1/ads/acme.shoes/rejections?" + HOUR, ACME).andExpect(jsonPath("$.clicks").value(6)).andExpect(jsonPath("$.reasons[*].reason", contains("DUPLICATE", "LATE")));
    }

    @Test
    void wrongQuestionsGetAProblemDocument() throws Exception {
        http.perform(get("/v1/ads/acme.shoes/clicks?" + HOUR)).andExpect(status().isUnauthorized());
        ask("/v1/ads/acme.shoes/clicks?" + HOUR, "guess").andExpect(status().isUnauthorized());
        ask("/v1/ads/acme.shoes/clicks?from=yesterday&to=today", ACME).andExpect(status().isBadRequest()).andExpect(content().contentType("application/problem+json"));
        ask("/v1/top?" + HOUR + "&limit=5000", OPERATOR).andExpect(status().isBadRequest());
    }
}
