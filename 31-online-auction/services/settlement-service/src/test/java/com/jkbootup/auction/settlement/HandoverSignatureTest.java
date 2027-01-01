package com.jkbootup.auction.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class HandoverSignatureTest {
    static final long NOW = 1_800_000_000L;
    final HandoverSignature signature = new HandoverSignature("fedcba9876543210fedcba9876543210", Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC));

    @Test void aSignedOrderIsAcceptedAndAChangedOneIsNot() {
        String at = Long.toString(NOW), good = signature.sign(at, "{\"amount\":5000}");
        assertThat(signature.valid(at, good, "{\"amount\":5000}")).isTrue();
        assertThat(signature.valid(at, good, "{\"amount\":1}")).isFalse();
    }

    @Test void anOrderFromTenMinutesAgoIsRefused() {
        String at = Long.toString(NOW - 600);
        assertThat(signature.valid(at, signature.sign(at, "x"), "x")).isFalse();
    }

    @Test void missingOrBrokenHeadersAreRefusedWithoutAnError() {
        assertThat(signature.valid(null, null, "x")).isFalse();
        assertThat(signature.valid("soon", "00", "x")).isFalse();
        assertThat(signature.valid(Long.toString(NOW), "not hex", "x")).isFalse();
    }

    @Test void aMissingSecretStopsTheStart() {
        assertThatThrownBy(() -> new HandoverSignature("", Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
    }

    /** The other side has its own copy of this calculation. This value is checked in both services, so they cannot drift apart. */
    @Test void theSignatureIsTheOneThatTheAuctionServiceMakes() {
        assertThat(signature.sign("1800000000", "{\"auctionId\":7}")).isEqualTo("d561c75a6d37d0b9b3f551ecf9da03227160577fa52b8de14d222fc33d95ef00");
    }
}
