package com.jkbootup.urlshortener.redirect.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** PostgreSQL and Redis through Testcontainers. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest(properties = {"redirect.l1-ttl=1ms", "spring.datasource.hikari.read-only=true", "redirect.clicks.enabled=false"})
@AutoConfigureMockMvc
class RedirectIT {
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

    @BeforeAll
    static void schema() throws Exception {
        try (Connection c = writer(); var st = c.createStatement()) {
            st.execute(Files.readString(Path.of("src/test/resources/links-contract.sql")));
        }
    }

    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;

    static Connection writer() throws Exception {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    static void insert(String key, String target, int code, Instant expires, Instant deleted) throws Exception {
        try (Connection c = writer(); PreparedStatement ps = c.prepareStatement(
                "INSERT INTO links (key, target, redirect_code, delete_token_hash, created_at, expires_at, deleted_at) VALUES (?,?,?,?,now(),?,?)")) {
            ps.setString(1, key); ps.setString(2, target); ps.setInt(3, code); ps.setString(4, "0".repeat(64));
            ps.setTimestamp(5, expires == null ? null : Timestamp.from(expires));
            ps.setTimestamp(6, deleted == null ? null : Timestamp.from(deleted));
            ps.executeUpdate();
        }
    }

    @Test
    void redirectsWith302AndFillsTheCache() throws Exception {
        insert("found1", "https://example.com/a?b=1", 302, null, null);
        mvc.perform(get("/found1")).andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/a?b=1"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
        assertThat(redis.opsForValue().get("link:found1")).isEqualTo("302|0|https://example.com/a?b=1");
        assertThat(redis.getExpire("link:found1")).isBetween(Duration.ofMinutes(53).toSeconds(), Duration.ofMinutes(67).toSeconds());
    }

    @Test
    void a301LinkMayBeCachedByTheBrowser() throws Exception {
        insert("perm01", "https://example.com/p", 301, null, null);
        mvc.perform(get("/perm01")).andExpect(status().isMovedPermanently())
                .andExpect(header().string("Cache-Control", "max-age=86400, public"));
    }

    @Test
    void servesFromRedisWhenTheDatabaseRowIsGone() throws Exception {
        insert("cached1", "https://example.com/c", 302, null, null);
        mvc.perform(get("/cached1")).andExpect(status().isFound());
        try (Connection c = writer(); var st = c.createStatement()) { st.execute("DELETE FROM links WHERE key = 'cached1'"); }
        Thread.sleep(5);   // in-process entry (1 ms) has expired
        mvc.perform(get("/cached1")).andExpect(status().isFound());
    }

    @Test
    void unknownKeysAre404AndRememberedNegatively() throws Exception {
        mvc.perform(get("/unknown1")).andExpect(status().isNotFound());
        assertThat(redis.hasKey("neg:unknown1")).isTrue();
        assertThat(redis.getExpire("neg:unknown1")).isBetween(1L, 60L);
        mvc.perform(get("/a")).andExpect(status().isNotFound());                 // malformed: never reaches Redis
        assertThat(redis.hasKey("neg:a")).isFalse();
    }

    @Test
    void deletedAndExpiredLinksAre410() throws Exception {
        insert("deleted1", "https://example.com/d", 302, null, Instant.now().minusSeconds(10));
        insert("expired1", "https://example.com/e", 302, Instant.now().minusSeconds(10), null);
        mvc.perform(get("/deleted1")).andExpect(status().isGone());
        mvc.perform(get("/expired1")).andExpect(status().isGone());
        assertThat(redis.hasKey("tomb:deleted1")).isTrue();
    }

    @Test
    void aTombstoneWrittenByUrlServiceBeatsACachedLink() throws Exception {
        insert("tomb001", "https://example.com/t", 302, null, null);
        mvc.perform(get("/tomb001")).andExpect(status().isFound());
        redis.opsForValue().set("tomb:tomb001", "1", Duration.ofMinutes(10));    // what url-service does on delete
        Thread.sleep(5);
        mvc.perform(get("/tomb001")).andExpect(status().isGone());
    }

    @Test
    void aLinkWithTheNonHttpSchemeIsNeverEmitted() throws Exception {
        insert("evil001", "javascript:alert(1)", 302, null, null);
        mvc.perform(get("/evil001")).andExpect(status().isNotFound());
    }

    @Test
    void healthIsUp() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
