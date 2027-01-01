package com.jkbootup.hotel.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.hotel.core.Tokens.Caller;
import com.jkbootup.hotel.core.Tokens.Role;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class StatusAndTokensTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2027-03-01T10:00:00Z");
    private final Tokens tokens = new Tokens(SECRET, Duration.ofHours(1), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test void a_running_payment_never_expires_directly() {
        assertThat(Status.PAYING.next()).containsExactlyInAnyOrder(Status.CONFIRMED, Status.HELD);
        assertThatThrownBy(() -> Status.PAYING.to(Status.EXPIRED)).isInstanceOf(IllegalStateException.class);
    }

    @Test void every_status_stands_in_at_most_one_counter_and_final_ones_in_none() {
        for (Status s : Status.values()) {
            assertThat(s.isHeld() && s.isSold()).isFalse();
            if (s.isFinal()) assertThat(s.isHeld() || s.isSold()).as(s.name()).isFalse();
            else assertThat(s.isHeld() || s.isSold()).as(s.name()).isTrue();
        }
    }

    @Test void a_token_names_its_caller() {
        assertThat(tokens.verify(tokens.issue(new Caller("mira", Role.STAFF)))).contains(new Caller("mira", Role.STAFF));
    }

    @Test void a_changed_an_old_and_a_foreign_token_are_refused() {
        String t = tokens.issue(new Caller("mira", Role.GUEST));
        String staff = tokens.issue(new Caller("mira", Role.STAFF));
        assertThat(tokens.verify(staff.substring(0, staff.indexOf('.')) + t.substring(t.indexOf('.')))).isEmpty();
        assertThat(new Tokens(SECRET, Duration.ofHours(1), Clock.fixed(NOW.plusSeconds(3600), ZoneOffset.UTC)).verify(t)).isEmpty();
        assertThat(new Tokens("another-secret-another-secret-12", Duration.ofHours(1), Clock.fixed(NOW, ZoneOffset.UTC)).verify(t)).isEmpty();
        for (String bad : new String[] {"", ".", "a.b", "a"}) assertThat(tokens.verify(bad)).isEmpty();
    }

    @Test void a_short_secret_stops_the_start() {
        assertThatThrownBy(() -> new Tokens("short", Duration.ofHours(1), Clock.systemUTC())).isInstanceOf(IllegalArgumentException.class);
    }
}
