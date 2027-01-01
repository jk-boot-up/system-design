package com.jkbootup.auction.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class TokensTest {
    static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    static Tokens at(Instant i) { return new Tokens("0123456789abcdef0123456789abcdef", Duration.ofHours(1), Clock.fixed(i, ZoneOffset.UTC)); }

    @Test void aTokenIsGoodUntilItExpiresAndUselessWhenChanged() {
        String token = at(NOW).issue("asha");
        assertThat(at(NOW.plusSeconds(3599)).user(token)).contains("asha");
        assertThat(at(NOW.plusSeconds(3600)).user(token)).isEmpty();
        assertThat(at(NOW).user(token.replace("asha", "chen"))).isEmpty();
        assertThat(at(NOW).user("rubbish")).isEmpty();
        assertThat(at(NOW).user("a.b.%%%")).isEmpty();
    }

    @Test void anAliasIsStableInOneAuctionAndDifferentInTheNext() {
        Tokens t = at(NOW);
        assertThat(t.alias(1, "asha")).isEqualTo(t.alias(1, "asha")).isNotEqualTo(t.alias(2, "asha")).doesNotContain("asha");
        assertThat(t.alias(1, null)).isNull();
    }

    @Test void aShortSecretStopsTheStart() {
        assertThatThrownBy(() -> new Tokens("short", Duration.ofHours(1), Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
    }
}
