package com.jkbootup.notify.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class CoreTest {
    // ---- backoff
    @Test
    void backoffCeilingDoublesUpToTheCap() {
        var base = Duration.ofSeconds(2); var cap = Duration.ofMinutes(5);
        assertThat(Backoff.ceiling(1, base, cap)).isEqualTo(Duration.ofSeconds(2));
        assertThat(Backoff.ceiling(2, base, cap)).isEqualTo(Duration.ofSeconds(4));
        assertThat(Backoff.ceiling(5, base, cap)).isEqualTo(Duration.ofSeconds(32));
        assertThat(Backoff.ceiling(9, base, cap)).isEqualTo(cap);                          // 512 s > 300 s
        assertThat(Backoff.ceiling(500, base, cap)).isEqualTo(cap);                        // no overflow
    }

    @Test
    void jitteredDelaysStayWithinTheCeilingAndActuallySpread() {
        var random = RandomGenerator.getDefault();
        var seen = new java.util.HashSet<Long>();
        for (int i = 0; i < 1000; i++) {
            Duration d = Backoff.delay(4, Duration.ofSeconds(1), Duration.ofMinutes(1), random);
            assertThat(d).isBetween(Duration.ZERO, Duration.ofSeconds(8));
            seen.add(d.toMillis());
        }
        assertThat(seen.size()).isGreaterThan(500);                                         // not a fixed delay
    }

    // ---- templates
    @Test
    void rendersParametersAndEscapesEmailHtmlOnly() {
        String t = "Hi {{ name }}, order {{order_id}} shipped";
        assertThat(TemplateRenderer.render(t, Map.of("name", "<b>Ann</b> & co", "order_id", "42"), Channel.EMAIL))
                .isEqualTo("Hi &lt;b&gt;Ann&lt;/b&gt; &amp; co, order 42 shipped");
        assertThat(TemplateRenderer.render(t, Map.of("name", "Ann $1 \\ x", "order_id", "42"), Channel.SMS)).isEqualTo("Hi Ann $1 \\ x, order 42 shipped");
    }

    @Test
    void aMissingParameterIsAnErrorNotABlank() {
        assertThatThrownBy(() -> TemplateRenderer.render("Hi {{name}}", Map.of(), Channel.PUSH))
                .isInstanceOfSatisfying(TemplateRenderer.MissingParameterException.class, e -> assertThat(e.name).isEqualTo("name"));
    }

    // ---- quiet hours
    private static final ZoneId NY = ZoneId.of("America/New_York");

    @Test
    void aWindowAcrossMidnightIsRecognisedInTheUsersZone() {
        var q = new QuietHours(LocalTime.of(22, 0), LocalTime.of(7, 0), NY);
        assertThat(q.contains(Instant.parse("2026-12-06T03:30:00Z"))).isTrue();            // 22:30 New York (EST = UTC-5)
        assertThat(q.contains(Instant.parse("2026-12-06T10:00:00Z"))).isTrue();            // 05:00
        assertThat(q.contains(Instant.parse("2026-12-06T12:00:00Z"))).isFalse();           // 07:00 exactly: window is [start, end)
        assertThat(q.contains(Instant.parse("2026-12-06T18:00:00Z"))).isFalse();           // 13:00
        assertThat(q.nextAllowed(Instant.parse("2026-12-06T03:30:00Z"))).isEqualTo(Instant.parse("2026-12-06T12:00:00Z"));   // wait until 07:00 local
        assertThat(q.nextAllowed(Instant.parse("2026-12-06T05:00:00Z"))).isEqualTo(Instant.parse("2026-12-06T12:00:00Z"));   // 00:00 local, same morning
        assertThat(q.nextAllowed(Instant.parse("2026-12-06T18:00:00Z"))).isEqualTo(Instant.parse("2026-12-06T18:00:00Z"));   // not quiet: unchanged
    }

    @Test
    void aDaytimeWindowAndNoWindow() {
        var lunch = new QuietHours(LocalTime.of(12, 0), LocalTime.of(13, 0), ZoneId.of("UTC"));
        assertThat(lunch.contains(Instant.parse("2026-12-06T12:30:00Z"))).isTrue();
        assertThat(lunch.nextAllowed(Instant.parse("2026-12-06T12:30:00Z"))).isEqualTo(Instant.parse("2026-12-06T13:00:00Z"));
        assertThat(new QuietHours(LocalTime.of(8, 0), LocalTime.of(8, 0), NY).active()).isFalse();
        assertThat(new QuietHours(null, null, NY).contains(Instant.now())).isFalse();
    }

    @Test
    void theWindowEndFollowsDaylightSavingTime() {
        var q = new QuietHours(LocalTime.of(22, 0), LocalTime.of(7, 0), NY);
        // 2026-03-08 is the spring-forward day in New York; 06:00 local is EDT (UTC-4) = 10:00Z, window ends 07:00 EDT = 11:00Z
        assertThat(q.nextAllowed(Instant.parse("2026-03-08T10:00:00Z"))).isEqualTo(Instant.parse("2026-03-08T11:00:00Z"));
    }
}
