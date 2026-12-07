package com.jkbootup.urlshortener.clicks;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class ClickAggregatorTest {
    static final long DEC6 = 1796551200000L;           // 2026-12-06T10:00:00Z
    static final long DEC7 = DEC6 + 86_400_000L;

    @Test
    void foldsEventsIntoPerKeyPerDayCounts() {
        var counts = ClickAggregator.aggregate(List.of(
                new ClickEvent("abc", DEC6, "browser"), new ClickEvent("abc", DEC6 + 5, "bot"),
                new ClickEvent("abc", DEC7, "browser"), new ClickEvent("def", DEC6, "other")));
        assertThat(counts).hasSize(3)
                .containsEntry(new ClickAggregator.Bucket("abc", LocalDate.of(2026, 12, 6)), 2L)
                .containsEntry(new ClickAggregator.Bucket("abc", LocalDate.of(2026, 12, 7)), 1L)
                .containsEntry(new ClickAggregator.Bucket("def", LocalDate.of(2026, 12, 6)), 1L);
    }

    @Test
    void daysAreUtcAtTheBoundary() {
        assertThat(new ClickEvent("abc", 1796515199999L, "x").day()).isEqualTo(LocalDate.of(2026, 12, 5));   // 23:59:59.999Z
        assertThat(new ClickEvent("abc", 1796515200000L, "x").day()).isEqualTo(LocalDate.of(2026, 12, 6));   // 00:00:00Z
    }

    @Test
    void validatesEvents() {
        assertThat(new ClickEvent("abc", DEC6, "x").valid()).isTrue();
        assertThat(new ClickEvent("a", DEC6, "x").valid()).isFalse();
        assertThat(new ClickEvent("has space", DEC6, "x").valid()).isFalse();
        assertThat(new ClickEvent(null, DEC6, "x").valid()).isFalse();
        assertThat(new ClickEvent("abc", 0, "x").valid()).isFalse();
    }
}
