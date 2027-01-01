package com.jkbootup.hotel.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StayAndTimeTest {
    static final LocalDate D = LocalDate.of(2027, 3, 1);

    private static HotelTime at(String zone) { return new HotelTime(ZoneId.of(zone), LocalTime.of(15, 0)); }

    @Test void the_departure_day_is_not_a_night() {
        Stay s = new Stay(D, D.plusDays(3));
        assertThat(s.nights()).containsExactly(D, D.plusDays(1), D.plusDays(2));
        assertThat(s.length()).isEqualTo(3);
        assertThatThrownBy(() -> new Stay(D, D)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void leaving_and_arriving_on_one_day_is_no_overlap() {
        assertThat(new Stay(D, D.plusDays(2)).overlaps(new Stay(D.plusDays(2), D.plusDays(4)))).isFalse();
        assertThat(new Stay(D, D.plusDays(3)).overlaps(new Stay(D.plusDays(2), D.plusDays(4)))).isTrue();
    }

    @Test void two_stays_overlap_exactly_when_they_share_a_night() {
        Random r = new Random(26);
        for (int i = 0; i < 2_000; i++) {
            Stay a = random(r), b = random(r);
            var shared = new HashSet<>(a.nights());
            shared.retainAll(b.nights());
            assertThat(a.overlaps(b)).as("%s %s", a, b).isEqualTo(!shared.isEmpty()).isEqualTo(b.overlaps(a));
        }
    }

    private static Stay random(Random r) { LocalDate in = D.plusDays(r.nextInt(12)); return new Stay(in, in.plusDays(1 + r.nextInt(6))); }

    @Test void the_nights_after_a_date_are_the_ones_given_back() {
        Stay s = new Stay(D, D.plusDays(4));
        assertThat(s.nightsFrom(D.plusDays(2))).containsExactly(D.plusDays(2), D.plusDays(3));
        assertThat(s.nightsFrom(D.plusDays(9))).isEmpty();
        assertThat(s.nightsFrom(D.minusDays(1))).hasSize(4);
    }

    @ParameterizedTest
    @CsvSource({"Pacific/Honolulu, 2027-03-01", "America/New_York, 2027-03-01", "Asia/Tokyo, 2027-03-02", "Pacific/Kiritimati, 2027-03-02"})
    void one_instant_is_a_different_date_in_different_hotels(String zone, LocalDate date) {
        assertThat(at(zone).businessDate(Instant.parse("2027-03-02T00:00:00Z"))).isEqualTo(date);
    }

    @Test void one_in_the_morning_still_belongs_to_the_night_before() {
        HotelTime berlin = at("Europe/Berlin");
        assertThat(berlin.businessDate(Instant.parse("2027-03-02T00:00:00Z"))).isEqualTo(D);                    // 01:00 in Berlin
        assertThat(berlin.businessDate(Instant.parse("2027-03-02T05:00:00Z"))).isEqualTo(D.plusDays(1));       // 06:00 in Berlin
    }

    @ParameterizedTest
    @CsvSource({
        "America/New_York, 2027-03-15, 47",        // clocks go forward on 14 March 2027
        "America/New_York, 2027-11-08, 49",        // and back on 7 November
        "Asia/Kolkata,     2027-03-15, 48"})
    void the_cancellation_deadline_keeps_the_time_on_the_wall(String zone, LocalDate checkIn, long hours) {
        HotelTime t = at(zone);
        Instant deadline = t.cancelBy(new Stay(checkIn, checkIn.plusDays(1)), 2);
        assertThat(deadline.atZone(t.zone()).toLocalTime()).isEqualTo(LocalTime.of(15, 0));
        assertThat(Duration.between(deadline, checkIn.atTime(15, 0).atZone(t.zone())).toHours()).isEqualTo(hours);
    }
}
