package com.jkbootup.chat.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class CoreTest {
    static final class TestClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T10:00:00Z"));
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId z) { return this; }
        public Instant instant() { return now.get(); }
    }

    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    void aTokenRoundTripsAndExpires() {
        var clock = new TestClock();
        var tokens = new TokenService(SECRET, Duration.ofMinutes(15), clock);
        String t = tokens.issue("alice@example.com");
        assertThat(tokens.verify(t)).contains("alice@example.com");
        clock.now.set(clock.now.get().plus(Duration.ofMinutes(15)));
        assertThat(tokens.verify(t)).isEmpty();
    }

    @Test
    void tamperedForeignAndMalformedTokensAreRejected() {
        var clock = new TestClock();
        var tokens = new TokenService(SECRET, Duration.ofMinutes(15), clock);
        String t = tokens.issue("alice");
        String[] p = t.split("\\.");
        String forgedUser = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("admin".getBytes());
        assertThat(tokens.verify(forgedUser + "." + p[1] + "." + p[2])).isEmpty();                       // another user, old signature
        assertThat(tokens.verify(p[0] + "." + (Long.parseLong(p[1]) + 3600) + "." + p[2])).isEmpty();      // extended expiry
        assertThat(new TokenService("another-secret-another-secret-123", Duration.ofMinutes(15), clock).verify(t)).isEmpty();
        for (String bad : new String[] {"", "a.b", "a.b.c.d", "....", "x.y.z", null}) assertThat(tokens.verify(bad)).as(String.valueOf(bad)).isEmpty();
        assertThatThrownBy(() -> tokens.issue("bad user!")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theFrameLimiterAllowsABurstThenTheSteadyRate() {
        var limiter = new FrameLimiter(10, 5, 0);
        for (int i = 0; i < 5; i++) assertThat(limiter.tryAcquire(0)).isTrue();
        assertThat(limiter.tryAcquire(0)).isFalse();                                   // burst spent
        assertThat(limiter.tryAcquire(99_000_000L)).isFalse();                         // 0.99 token after 99 ms
        assertThat(limiter.tryAcquire(100_000_000L)).isTrue();                         // 1 token after 100 ms at 10/s
        assertThat(limiter.tryAcquire(100_000_000L)).isFalse();
        assertThat(limiter.tryAcquire(10_000_000_000L)).isTrue();                      // refill is capped at the burst
        for (int i = 0; i < 4; i++) assertThat(limiter.tryAcquire(10_000_000_000L)).isTrue();
        assertThat(limiter.tryAcquire(10_000_000_000L)).isFalse();
    }
}
