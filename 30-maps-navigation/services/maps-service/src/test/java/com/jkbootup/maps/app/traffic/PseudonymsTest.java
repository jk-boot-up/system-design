package com.jkbootup.maps.app.traffic;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PseudonymsTest {
    private static final long MONDAY = 1_767_614_400_000L, DAY = 86_400_000L;
    private final Pseudonyms p = new Pseudonyms("a key for tests".getBytes());

    @Test
    void the_same_vehicle_keeps_its_number_for_a_day_only() {
        long number = p.of("vehicle-1", MONDAY);
        assertThat(p.of("vehicle-1", MONDAY + 3_600_000)).isEqualTo(number);
        assertThat(p.of("vehicle-1", MONDAY + DAY)).isNotEqualTo(number);
        assertThat(p.of("vehicle-2", MONDAY)).isNotEqualTo(number);
    }

    @Test
    void without_the_key_the_number_cannot_be_recomputed() {
        assertThat(new Pseudonyms("another key".getBytes()).of("vehicle-1", MONDAY)).isNotEqualTo(p.of("vehicle-1", MONDAY));
    }
}
