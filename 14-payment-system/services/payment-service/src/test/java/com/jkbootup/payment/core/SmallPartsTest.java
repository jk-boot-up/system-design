package com.jkbootup.payment.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SmallPartsTest {
    private static final String OLD = "old-secret-0123456789", NEW = "new-secret-0123456789", BODY = "{\"id\":\"evt_1\"}";
    private final Clock clock = Clock.fixed(Instant.ofEpochSecond(1_800_000_000L), ZoneOffset.UTC);
    private final WebhookSignature signature = new WebhookSignature(List.of(NEW, OLD), Duration.ofMinutes(5), clock);

    private static String header(String secret, long time, String body) { return "t=" + time + ",v1=" + WebhookSignature.sign(secret, Long.toString(time), body); }

    @Test void bothSecretsAreGoodDuringARotation() {
        assertThat(signature.valid(header(OLD, 1_800_000_000L, BODY), BODY)).isTrue();
        assertThat(signature.valid(header(NEW, 1_800_000_000L, BODY), BODY)).isTrue();
        assertThat(signature.valid(header("another-secret-0123456", 1_800_000_000L, BODY), BODY)).isFalse();
    }

    @Test void aChangedBodyOrTimeIsRefused() {
        String h = header(NEW, 1_800_000_000L, BODY);
        assertThat(signature.valid(h, BODY + " ")).isFalse();
        assertThat(signature.valid(h.replace("t=1800000000", "t=1800000001"), BODY)).isFalse();
    }

    @Test void aRecordedMessageGetsTooOld() {
        assertThat(signature.valid(header(NEW, 1_800_000_000L - 300, BODY), BODY)).isTrue();
        assertThat(signature.valid(header(NEW, 1_800_000_000L - 301, BODY), BODY)).isFalse();
        assertThat(signature.valid(header(NEW, 1_800_000_000L + 301, BODY), BODY)).isFalse();
    }

    @Test void nonsenseIsRefusedWithoutAnException() {
        for (String h : new String[] {null, "", "t=,v1=", "t=abc,v1=00", "v1=00", "t=99999999999999999999,v1=0"}) assertThat(signature.valid(h, BODY)).isFalse();
        assertThatThrownBy(() -> new WebhookSignature(List.of("short"), Duration.ofMinutes(1), clock)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void theFingerprintSeesWhereOnePartEnds() {
        assertThat(Fingerprint.of("ab", "c")).isNotEqualTo(Fingerprint.of("a", "bc"));
        assertThat(Fingerprint.of("a", 1L)).isEqualTo(Fingerprint.of("a", 1L));
    }

    @Test void backoffDoublesStaysInItsUpperHalfAndStopsAtTheCap() {
        Backoff b = new Backoff(Duration.ofSeconds(2), Duration.ofMinutes(10), new Random(1));
        for (int attempt = 1; attempt < 60; attempt++) {
            long limit = Math.min(600_000, 2_000L << Math.min(20, attempt - 1));
            for (int i = 0; i < 50; i++) assertThat(b.after(attempt).toMillis()).isBetween(limit / 2, limit);
        }
    }

    @Test void idsAreVersionSevenAndSortByTime() {
        Ids early = new Ids(clock, new Random(1)), late = new Ids(Clock.offset(clock, Duration.ofMillis(1)), new Random(2));
        UUID a = early.next(), b = late.next();
        assertThat(a.version()).isEqualTo(7);
        assertThat(a.variant()).isEqualTo(2);
        assertThat(a.toString()).isLessThan(b.toString());
    }

    @Test void idsOfOneMillisecondGrowTooAlsoForManyThreads() {
        Ids ids = new Ids(clock, new Random(3));                                    // the clock stands still
        String before = "";
        for (int i = 0; i < 10_000; i++) { String next = ids.next().toString(); assertThat(next).isGreaterThan(before); before = next; }
        assertThat(java.util.stream.IntStream.range(0, 20_000).parallel().mapToObj(_ -> ids.next().toString().substring(0, 18)).distinct()).hasSize(20_000);
    }
}
