package com.jkbootup.auction.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class BackoffTest {
    @Test void waitsDoubleUpToFiveMinutes() {
        assertThat(OutboxRelay.backoff(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(OutboxRelay.backoff(4)).isEqualTo(Duration.ofSeconds(8));
        assertThat(OutboxRelay.backoff(9)).isEqualTo(Duration.ofSeconds(256));
        assertThat(OutboxRelay.backoff(10)).isEqualTo(Duration.ofMinutes(5));
        assertThat(OutboxRelay.backoff(5000)).isEqualTo(Duration.ofMinutes(5));
    }

    @Test void timeInOneAuctionNeverGoesBack() {
        Instant last = Instant.parse("2026-12-07T10:00:00Z");
        assertThat(Endings.notBefore(last, last.minusMillis(40))).isEqualTo(last);
        assertThat(Endings.notBefore(last, last.plusMillis(40))).isEqualTo(last.plusMillis(40));
    }
}
