package com.jkbootup.urlshortener.redirect.clicks;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class AsyncClickSinkTest {
    final Clock clock = Clock.fixed(Instant.parse("2026-12-06T10:00:00Z"), ZoneOffset.UTC);
    final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    private double count(String outcome) {
        var c = metrics.find("redirect.clicks").tag("outcome", outcome).counter();
        return c == null ? 0 : c.count();
    }

    @Test
    void deliversEventsWithoutPersonalData() throws Exception {
        List<String> sent = new CopyOnWriteArrayList<>();
        try (var sink = new AsyncClickSink((k, j) -> sent.add(k + " " + j), 100, metrics, clock)) {
            sink.record("abc", "Mozilla/5.0 (Windows)");
            sink.record("def", "Googlebot/2.1");
            sink.record("ghi", null);
        }
        assertThat(sent).containsExactly(
                "abc {\"key\":\"abc\",\"ts\":1796551200000,\"client\":\"browser\"}",
                "def {\"key\":\"def\",\"ts\":1796551200000,\"client\":\"bot\"}",
                "ghi {\"key\":\"ghi\",\"ts\":1796551200000,\"client\":\"other\"}");
        assertThat(count("sent")).isEqualTo(3);
    }

    @Test
    void recordNeverBlocksEvenWhenTheSenderIsStuck() throws Exception {
        CountDownLatch stuck = new CountDownLatch(1);
        var sink = new AsyncClickSink((k, j) -> stuck.await(), 10, metrics, clock);
        long t0 = System.nanoTime();
        for (int i = 0; i < 1000; i++) sink.record("k" + i, "x");
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertThat(ms).as("1000 records while Kafka is hanging").isLessThan(500);
        assertThat(count("dropped_queue_full")).isGreaterThanOrEqualTo(980);   // capacity 10 (+ the one in flight)
        stuck.countDown();
        sink.close();
    }

    @Test
    void aFailingSenderDropsAndCountsButNeverThrows() throws Exception {
        try (var sink = new AsyncClickSink((k, j) -> { throw new java.io.IOException("broker down"); }, 10, metrics, clock)) {
            sink.record("abc", "x");
            sink.record("abd", "x");
        }
        assertThat(count("dropped_send_failed")).isEqualTo(2);
    }
}
