package com.jkbootup.auction.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class HandoverSignTest {
    /** The settlement service checks the same value, so the two copies of this calculation cannot drift apart. */
    @Test void theSignatureIsTheOneThatTheSettlementServiceExpects() {
        byte[] secret = "fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8);
        assertThat(HttpHandoverClient.sign(secret, "1800000000", "{\"auctionId\":7}")).isEqualTo("d561c75a6d37d0b9b3f551ecf9da03227160577fa52b8de14d222fc33d95ef00");
    }
}
