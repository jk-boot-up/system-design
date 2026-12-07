package com.jkbootup.typeahead.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jkbootup.typeahead.core.TokenService;
import com.jkbootup.typeahead.service.IngestService;
import com.jkbootup.typeahead.service.IngestService.Outcome;
import com.jkbootup.typeahead.service.SnapshotService;
import com.jkbootup.typeahead.store.QueryStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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

/** Real PostgreSQL through Testcontainers. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest(properties = {"typeahead.token-secret=0123456789abcdef0123456789abcdef", "typeahead.dev-tokens=true", "typeahead.jobs-enabled=false", "typeahead.min-score=3", "typeahead.user-searches-per-minute=30"})
@AutoConfigureMockMvc
class TypeaheadIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    static final class MutableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-07T10:00:00Z"));
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return now.get(); }
        void advance(Duration d) { now.updateAndGet(i -> i.plus(d)); }
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
    }

    @Autowired MockMvc mvc;
    @Autowired IngestService ingest;
    @Autowired SnapshotService snapshots;
    @Autowired QueryStore store;
    @Autowired MutableClock clock;
    @Autowired TokenService tokens;
    @Autowired JdbcClient db;

    private int n = 0;

    private String user() { return "user" + (++n) + "x" + System.nanoTime() % 100000; }

    /** n different users each search q once, then the counts are written and the trie rebuilt. */
    private void searches(String q, int users) {
        for (int i = 0; i < users; i++) assertThat(ingest.record(user(), q)).isEqualTo(Outcome.ACCEPTED);
    }

    private void publish() { ingest.flush(); snapshots.rebuild(); }

    private List<String> suggest(String prefix) {
        return snapshots.current().trie().suggest(prefix, 10).stream().map(h -> h.text()).toList();
    }

    @Test
    void searchesBecomeSuggestionsRankedByPopularity() {
        searches("zebra crossing", 12);
        searches("zebra finch", 30);
        searches("zebra", 5);
        publish();
        assertThat(suggest("zeb")).containsExactly("zebra finch", "zebra crossing", "zebra");
        assertThat(suggest("zebra c")).containsExactly("zebra crossing");
        assertThat(suggest("zebraa")).isEmpty();
    }

    @Test
    void aQuerySearchedTooRarelyIsNeverSuggested() {
        searches("quokka secret diary", 2);                                    // below min-score 3: could be one person's private query
        searches("quokka facts", 4);
        publish();
        assertThat(suggest("quokka")).containsExactly("quokka facts");
    }

    @Test
    void popularityFadesWithTimeAndNewTrendsOvertakeOldOnes() {
        searches("aurora old hit", 40);
        publish();
        assertThat(suggest("aurora")).containsExactly("aurora old hit");
        clock.advance(Duration.ofDays(14));                                     // two half-lives: 40 → 10
        searches("aurora new trend", 15);
        publish();
        assertThat(suggest("aurora")).containsExactly("aurora new trend", "aurora old hit");
        clock.advance(Duration.ofDays(28));                                     // four more half-lives: the old hit falls under the minimum
        snapshots.rebuild();
        assertThat(suggest("aurora")).doesNotContain("aurora old hit");
    }

    @Test
    void oneUserCannotPushAQueryUpByRepeatingIt() {
        String u = user();
        assertThat(ingest.record(u, "spam magnet")).isEqualTo(Outcome.ACCEPTED);
        for (int i = 0; i < 20; i++) assertThat(ingest.record(u, "Spam  Magnet")).isEqualTo(Outcome.DUPLICATE);     // same query within a minute counts once
        publish();
        assertThat(suggest("spam magnet")).isEmpty();                                                           // 1 < min-score
        String v = user();
        for (int i = 0; i < 30; i++) assertThat(ingest.record(v, "flood " + i)).isEqualTo(Outcome.ACCEPTED);
        assertThat(ingest.record(v, "flood 31")).isEqualTo(Outcome.THROTTLED);
        assertThat(ingest.record(user(), "   ")).isEqualTo(Outcome.INVALID);
    }

    @Test
    void blockedTermsDisappearAfterTheNextRebuild() {
        searches("bargain offensiveword deal", 10);
        searches("bargain bin", 10);
        publish();
        assertThat(suggest("bargain")).hasSize(2);
        store.block("offensiveword", "admin", clock.instant());
        snapshots.rebuild();
        assertThat(suggest("bargain")).containsExactly("bargain bin");
        assertThat(store.dataVersion()).isNotEqualTo("");
    }

    @Test
    void countsAreNeverLostWhileFlushingRunsConcurrently() throws Exception {
        AtomicInteger accepted = new AtomicInteger();
        List<Callable<Void>> jobs = new ArrayList<>();
        for (int t = 0; t < 16; t++) {
            jobs.add(() -> {
                for (int i = 0; i < 200; i++) {
                    if (ingest.record("w" + Thread.currentThread().threadId() + "x" + i, "concurrent query") == Outcome.ACCEPTED) accepted.incrementAndGet();
                    if (i % 50 == 0) ingest.flush();
                }
                return null;
            });
        }
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (Future<Void> f : pool.invokeAll(jobs)) f.get();
        }
        ingest.flush();
        Double total = db.sql("SELECT total FROM query_counts WHERE query = 'concurrent query'").query(Double.class).single();
        assertThat(total.intValue()).as("every accepted search was counted exactly once").isEqualTo(accepted.get());
        assertThat(accepted.get()).isGreaterThan(1000);
    }

    @Test
    void theSuggestEndpointIsCacheableAndRevalidatesWithAnEtag() throws Exception {
        searches("httpcache query", 10);
        publish();
        var first = mvc.perform(get("/api/v1/suggest").param("q", "HttpCache")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("max-age=30")))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("public")))
                .andExpect(jsonPath("$.prefix").value("httpcache")).andExpect(jsonPath("$.suggestions[0].text").value("httpcache query")).andReturn();
        String etag = first.getResponse().getHeader("ETag");
        assertThat(etag).startsWith("W/\"");
        mvc.perform(get("/api/v1/suggest").param("q", "httpcache").header("If-None-Match", etag)).andExpect(status().isNotModified());
        searches("httpcache other", 5);
        publish();
        mvc.perform(get("/api/v1/suggest").param("q", "httpcache").header("If-None-Match", etag)).andExpect(status().isOk()).andExpect(jsonPath("$.suggestions.length()").value(2));
        mvc.perform(get("/api/v1/suggest").param("q", "x".repeat(200))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/suggest").param("limit", "99")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/suggest").param("limit", "abc")).andExpect(status().isBadRequest());
    }

    @Test
    void searchesAndAdminNeedTokensAndTheRightRole() throws Exception {
        mvc.perform(post("/api/v1/searches").contentType(MediaType.APPLICATION_JSON).content("{\"q\":\"x\"}")).andExpect(status().isUnauthorized());
        String t = tokens.issue(user());
        mvc.perform(post("/api/v1/searches").header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content("{\"q\":\"api search\"}")).andExpect(status().isAccepted());
        mvc.perform(post("/api/v1/searches").header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content("{\"q\":\"\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/admin/rebuild").header("Authorization", "Bearer " + t)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/rebuild").header("Authorization", "Bearer " + tokens.issue("admin"))).andExpect(status().isOk()).andExpect(jsonPath("$.version").exists());
    }
}
