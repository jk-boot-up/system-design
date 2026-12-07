package com.jkbootup.urlshortener.url.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Real PostgreSQL through Testcontainers. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest(properties = "shortener.base-url=https://sho.rt")
@AutoConfigureMockMvc
class LinkApiIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired StringRedisTemplate redis;

    private MvcResult create(String body, String idempotencyKey) throws Exception {
        var request = post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content(body);
        if (idempotencyKey != null) request.header("Idempotency-Key", idempotencyKey);
        return mvc.perform(request).andReturn();
    }

    private JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    @Test
    void createsAGeneratedSevenCharacterLinkAndReturnsTheDeleteTokenOnce() throws Exception {
        MvcResult created = create("{\"target\":\"HTTPS://Example.com/a?x=1#frag\"}", null);
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        JsonNode link = body(created);
        String key = link.get("key").asString();
        assertThat(key).matches("[0-9A-Za-z]{7}");
        assertThat(link.get("shortUrl").asString()).isEqualTo("https://sho.rt/" + key);
        assertThat(link.get("target").asString()).isEqualTo("https://example.com/a?x=1");
        assertThat(link.get("redirectCode").asInt()).isEqualTo(302);
        assertThat(link.get("deleteToken").asString()).hasSizeGreaterThan(30);
        assertThat(created.getResponse().getHeader("Location")).isEqualTo("/api/v1/links/" + key);
        assertThat(created.getResponse().getHeader("Cache-Control")).contains("no-store");

        mvc.perform(get("/api/v1/links/" + key)).andExpect(status().isOk())
                .andExpect(jsonPath("$.target").value("https://example.com/a?x=1"))
                .andExpect(jsonPath("$.deleteToken").doesNotExist());
    }

    @Test
    void customAliasWorksAndASecondUseIsAConflictProblem() throws Exception {
        assertThat(create("{\"target\":\"https://example.com/\",\"alias\":\"my-alias\"}", null).getResponse().getStatus()).isEqualTo(201);
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content("{\"target\":\"https://example.org/\",\"alias\":\"my-alias\"}"))
                .andExpect(status().isConflict())
                .andExpect(header().string("Content-Type", "application/problem+json"))
                .andExpect(jsonPath("$.code").value("ALIAS_TAKEN"))
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void aliasesThatCouldCollideWithGeneratedKeysOrAreMalformedAreRejected() throws Exception {
        for (String alias : List.of("abcdefg", "ab", "has space", "api", "x".repeat(33))) {
            mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"target\":\"https://example.com/\",\"alias\":\"" + alias + "\"}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_ALIAS"));
        }
        assertThat(create("{\"target\":\"https://example.com/\",\"alias\":\"abc-def\"}", null).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void sameIdempotencyKeyReplaysWithoutCreatingASecondLink() throws Exception {
        String idem = UUID.randomUUID().toString().replace("-", "");
        MvcResult first = create("{\"target\":\"https://example.com/idem\"}", idem);
        MvcResult second = create("{\"target\":\"https://example.com/idem\"}", idem);
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(second.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(second).get("key")).isEqualTo(body(first).get("key"));
        assertThat(body(second).has("deleteToken")).isFalse();

        MvcResult other = create("{\"target\":\"https://example.com/different\"}", idem);
        assertThat(other.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(other).get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void deleteNeedsTheTokenAndIsIdempotent() throws Exception {
        JsonNode link = body(create("{\"target\":\"https://example.com/del\"}", null));
        String key = link.get("key").asString();
        String token = link.get("deleteToken").asString();

        mvc.perform(delete("/api/v1/links/" + key)).andExpect(status().isUnauthorized()).andExpect(header().string("WWW-Authenticate", "Bearer"));
        mvc.perform(delete("/api/v1/links/" + key).header("Authorization", "Bearer wrong")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/links/" + key)).andExpect(status().isOk());
        mvc.perform(delete("/api/v1/links/" + key).header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/links/" + key).header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/links/" + key)).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("LINK_GONE"));
    }

    @Test
    void anExpiredLinkIsGone() throws Exception {
        String expires = Instant.now().plusSeconds(3600).toString();
        String key = body(create("{\"target\":\"https://example.com/exp\",\"expiresAt\":\"" + expires + "\"}", null)).get("key").asString();
        mvc.perform(get("/api/v1/links/" + key)).andExpect(status().isOk());
        jdbc.sql("UPDATE links SET expires_at = :t WHERE key = :k")
                .param("t", OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1)).param("k", key).update();
        mvc.perform(get("/api/v1/links/" + key)).andExpect(status().isGone());
    }

    @Test
    void badInputIsRejectedWithTheRightCodes() throws Exception {
        record Case(String body, int status, String code) {}
        for (Case c : List.of(
                new Case("{\"target\":\"ftp://example.com/\"}", 400, "INVALID_URL"),
                new Case("{\"target\":\"not a url\"}", 400, "INVALID_URL"),
                new Case("{}", 400, "INVALID_URL"),
                new Case("{\"target\":\"http://169.254.169.254/latest\"}", 422, "TARGET_REFUSED"),
                new Case("{\"target\":\"https://sho.rt/abc\"}", 422, "TARGET_REFUSED"),
                new Case("{\"target\":\"https://example.com/\",\"redirectCode\":307}", 400, "INVALID_REDIRECT_CODE"),
                new Case("{\"target\":\"https://example.com/\",\"expiresAt\":\"2001-01-01T00:00:00Z\"}", 400, "INVALID_EXPIRY"),
                new Case("{\"target\":\"https://example.com/\",\"surprise\":1}", 400, "INVALID_REQUEST"),
                new Case("not json", 400, "INVALID_REQUEST"))) {
            MvcResult r = create(c.body(), null);
            assertThat(r.getResponse().getStatus()).as(c.body()).isEqualTo(c.status());
            assertThat(body(r).get("code").asString()).as(c.body()).isEqualTo(c.code());
        }
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content("{\"target\":\"https://example.com/\"}").header("Idempotency-Key", "short"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
    }

    @Test
    void unknownAndMalformedKeysAreNotFound() throws Exception {
        mvc.perform(get("/api/v1/links/doesnotexist")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("LINK_NOT_FOUND"));
        mvc.perform(get("/api/v1/links/a")).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/links/doesnotexist").header("Authorization", "Bearer x")).andExpect(status().isNotFound());
    }

    @Test
    void concurrentCreatesNeverProduceTheSameKeyAndUseFewSequenceCalls() throws Exception {
        long before = jdbc.sql("SELECT last_value FROM key_block_seq").query(Long.class).single();
        Set<String> keys = ConcurrentHashMap.newKeySet();
        IntStream.range(0, 400).parallel().forEach(i -> {
            try {
                keys.add(body(create("{\"target\":\"https://example.com/p/" + i + "\"}", null)).get("key").asString());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(keys).hasSize(400);
        long after = jdbc.sql("SELECT last_value FROM key_block_seq").query(Long.class).single();
        assertThat(after - before).isLessThanOrEqualTo(10_000L * 2);   // at most one more block was leased for 400 links
    }


    @Test
    void deletingWritesATombstoneAndDropsTheCachedLinkAndCreatingClearsANegativeEntry() throws Exception {
        redis.opsForValue().set("neg:cache-alias", "1");                       // someone visited the alias before it existed
        JsonNode link = body(create("{\"target\":\"https://example.com/c\",\"alias\":\"cache-alias\"}", null));
        assertThat(redis.hasKey("neg:cache-alias")).isFalse();

        redis.opsForValue().set("link:cache-alias", "302|0|https://example.com/c");   // what redirect-service would have cached
        mvc.perform(delete("/api/v1/links/cache-alias").header("Authorization", "Bearer " + link.get("deleteToken").asString()))
                .andExpect(status().isNoContent());
        assertThat(redis.hasKey("tomb:cache-alias")).isTrue();
        assertThat(redis.getExpire("tomb:cache-alias")).isBetween(1L, 600L);
        assertThat(redis.hasKey("link:cache-alias")).isFalse();
    }
    @Test
    void healthEndpointIsUp() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
