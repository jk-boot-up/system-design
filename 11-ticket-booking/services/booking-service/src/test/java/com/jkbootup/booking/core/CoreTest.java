package com.jkbootup.booking.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class CoreTest {
    @Test
    void rowNamesRunAToZThenAA() {
        assertThat(SeatLabels.rowName(0)).isEqualTo("A");
        assertThat(SeatLabels.rowName(25)).isEqualTo("Z");
        assertThat(SeatLabels.rowName(26)).isEqualTo("AA");
        assertThat(SeatLabels.rowName(27)).isEqualTo("AB");
        assertThat(SeatLabels.seat(2, 12)).isEqualTo("C-12");
        assertThat(SeatLabels.valid("C-12")).isTrue();
        assertThat(SeatLabels.valid("c-12")).isFalse();
        assertThat(SeatLabels.valid("C12")).isFalse();
        assertThat(SeatLabels.valid("C-12; DROP")).isFalse();
    }

    @Test
    void paymentsAreIdempotentPerKey() {
        var p = new SimulatedPayments();
        var a = p.charge("hold-1", 100, "pay_ok");
        var b = p.charge("hold-1", 100, "pay_declined");
        assertThat(a.approved()).isTrue();
        assertThat(b.reference()).isEqualTo(a.reference());                       // the first answer stands
        assertThat(p.charge("hold-2", 100, "pay_declined").approved()).isFalse();
        assertThat(p.charge("hold-3", 100, "nope").approved()).isFalse();
    }

    @Test
    void tokensRoundTripAndExpire() {
        var now = new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        Clock c = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId z) { return this; }
            public Instant instant() { return now.get(); }
        };
        var t = new TokenService("0123456789abcdef0123456789abcdef", Duration.ofMinutes(1), c);
        String tok = t.issue("alice");
        assertThat(t.verify(tok)).contains("alice");
        assertThat(t.verify(tok + "x")).isEmpty();
        now.set(now.get().plusSeconds(61));
        assertThat(t.verify(tok)).isEmpty();
    }
}
