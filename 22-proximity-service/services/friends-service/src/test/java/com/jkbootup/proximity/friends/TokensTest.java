package com.jkbootup.proximity.friends;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class TokensTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    private static Tokens at(Instant t, String secret) { return new Tokens(secret, Duration.ofHours(1), Clock.fixed(t, ZoneOffset.UTC)); }

    @Test
    void aTokenIsValidForItsTimeAndOnlyWithItsSignature() {
        String t = at(NOW, SECRET).issue("mara");
        assertThat(at(NOW.plusSeconds(3_599), SECRET).verify(t)).contains("mara");
        assertThat(at(NOW.plusSeconds(3_600), SECRET).verify(t)).isEmpty();
        assertThat(at(NOW, SECRET.replace('0', '1')).verify(t)).isEmpty();
        assertThat(at(NOW, SECRET).verify(t.replace("mara", "ilo"))).isEmpty();
        assertThat(at(NOW, SECRET).verify(null)).isEmpty();
        assertThat(at(NOW, SECRET).verify("a.b.c")).isEmpty();
        assertThatThrownBy(() -> at(NOW, SECRET).issue("no.dots")).isInstanceOf(IllegalArgumentException.class);
    }
}
