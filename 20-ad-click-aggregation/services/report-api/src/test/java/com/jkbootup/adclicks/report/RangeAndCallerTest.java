package com.jkbootup.adclicks.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RangeAndCallerTest {
    @ParameterizedTest
    @CsvSource({"2026-01-31T10:00:30Z, 2026-01-31T10:05:00Z, minute", "2026-01-31T10:30:00Z, 2026-01-31T12:00:00Z, hour",
                "2026-01-31T10:05:00Z, 2026-01-31T10:05:00Z, minute", "2026-01-01T00:00:00Z, 2026-01-04T00:00:00Z, minute",
                "2026-01-01T00:00:00Z, 2026-06-01T00:00:00Z, hour", "2026-01-01T00:00:00Z, 2026-01-02T00:00:00Z, day"})
    void rangesThatMakeNoSenseOrCostTooMuchAreRefused(Instant from, Instant to, String step) {
        assertThatThrownBy(() -> Range.of(from, to, step)).isInstanceOf(Problems.BadRequest.class);
    }

    @Test
    void anAdvertiserSeesOnlyItsOwnAds() {
        Caller acme = new Caller("acme");
        assertThat(acme.maySee("acme.shoes")).isTrue();
        assertThat(acme.maySee("acme2.shoes")).isFalse();
        assertThat(acme.maySee("acme")).isFalse();
        assertThat(new Caller("*").maySee("globex.anvil")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"acme", "acme:short", "ac%me:long-enough-long-enough", ":long-enough-long-enough"})
    void keysThatAreTooShortOrHaveNoOwnerStopTheStart(String key) {
        assertThatThrownBy(() -> new ReportProperties(List.of(key), 8)).isInstanceOf(IllegalArgumentException.class);
    }
}
