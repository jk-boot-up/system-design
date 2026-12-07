package com.jkbootup.pastebin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PasteServiceTest {
    final FakeKv kv = new FakeKv();
    final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T10:00:00Z"));
    final Clock clock = new Clock() {
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId z) { return this; }
        public Instant instant() { return now.get(); }
    };
    final PasteProperties props = new PasteProperties(List.of("http://kv"), Duration.ofSeconds(1), 1024, Duration.ofDays(7), Duration.ofDays(365), "https://paste.example");
    final PasteService service = new PasteService(kv, props, JsonMapper.builder().findAndAddModules().build(), clock);

    private static void assertApi(Runnable r, int status, String code) {
        assertThatThrownBy(r::run).isInstanceOfSatisfying(PasteService.ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(status);
            assertThat(e.code()).isEqualTo(code);
        });
    }

    @Test
    void createsAnUnguessableIdAndStoresTheTtlInTheStore() {
        var c = service.create("print('hi')", "python", 3600L);
        assertThat(c.id()).matches("[0-9A-Za-z]{12}");
        assertThat(c.deleteToken()).hasSizeGreaterThan(30);
        assertThat(kv.ttls.get("paste:" + c.id())).isEqualTo(3600);
        assertThat(c.paste().expiresAt()).isEqualTo(Instant.parse("2026-12-06T11:00:00Z"));
        assertThat(kv.data.get("paste:" + c.id())).doesNotContain(c.deleteToken());       // only the hash is stored
        assertThat(PasteService.newId()).isNotEqualTo(PasteService.newId());
    }

    @Test
    void readsBackWhatWasStored() {
        var c = service.create("héllo ✓", null, null);
        var p = service.get(c.id());
        assertThat(p.content()).isEqualTo("héllo ✓");
        assertThat(p.sizeBytes()).isEqualTo("héllo ✓".getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        assertThat(p.expiresAt()).isEqualTo(now.get().plus(Duration.ofDays(7)));
    }

    @Test
    void anExpiredPasteIsNotFoundEvenIfTheStoreStillHasIt() {
        var c = service.create("x", null, 60L);
        now.set(now.get().plusSeconds(61));
        assertApi(() -> service.get(c.id()), 404, "PASTE_NOT_FOUND");
    }

    @Test
    void deleteNeedsTheTokenAndRemovesThePaste() {
        var c = service.create("secret", null, null);
        assertApi(() -> service.delete(c.id(), null), 401, "TOKEN_REQUIRED");
        assertApi(() -> service.delete(c.id(), "wrong"), 403, "TOKEN_INVALID");
        service.delete(c.id(), c.deleteToken());
        assertApi(() -> service.get(c.id()), 404, "PASTE_NOT_FOUND");
    }

    @Test
    void validatesInput() {
        assertApi(() -> service.create("", null, null), 400, "EMPTY_CONTENT");
        assertApi(() -> service.create(null, null, null), 400, "EMPTY_CONTENT");
        assertApi(() -> service.create("x".repeat(1025), null, null), 413, "CONTENT_TOO_LARGE");
        assertApi(() -> service.create("é".repeat(600), null, null), 413, "CONTENT_TOO_LARGE");      // 1200 bytes: bytes count, not characters
        assertApi(() -> service.create("x", "Not Valid!", null), 400, "INVALID_LANGUAGE");
        assertApi(() -> service.create("x", null, 59L), 400, "INVALID_EXPIRY");
        assertApi(() -> service.create("x", null, Duration.ofDays(366).toSeconds()), 400, "INVALID_EXPIRY");
    }

    @Test
    void malformedIdsAreNotFoundWithoutTouchingTheStore() {
        kv.down = true;                                    // would be a 503 if the store were consulted
        assertApi(() -> service.get("short"), 404, "PASTE_NOT_FOUND");
        assertApi(() -> service.get("../../etc/passwd"), 404, "PASTE_NOT_FOUND");
    }

    @Test
    void aStoreOutageIsReportedAs503() {
        kv.down = true;
        assertApi(() -> service.create("x", null, null), 503, "STORE_UNAVAILABLE");
        assertApi(() -> service.get("AAAAAAAAAAAA"), 503, "STORE_UNAVAILABLE");
    }
}
