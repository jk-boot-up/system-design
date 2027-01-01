package com.jkbootup.scheduler.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CronExpressionTest {
    private static final ZoneId UTC = ZoneOffset.UTC, BERLIN = ZoneId.of("Europe/Berlin");

    private static List<String> fires(String cron, String from, ZoneId zone, int count) {
        List<String> out = new ArrayList<>();
        var next = CronExpression.parse(cron).next(Instant.parse(from), zone);
        while (next.isPresent() && out.size() < count) {
            out.add(next.get().toString());
            next = CronExpression.parse(cron).next(next.get(), zone);
        }
        return out;
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "*/15 * * * *        | 2027-01-01T10:07:00Z | 2027-01-01T10:15:00Z",
        "0 9 * * MON-FRI     | 2027-01-01T12:00:00Z | 2027-01-04T09:00:00Z",
        "0 0 L * *           | 2028-02-10T00:00:00Z | 2028-02-29T00:00:00Z",
        "0 0 29 2 *          | 2027-01-01T00:00:00Z | 2028-02-29T00:00:00Z",
        "0 0 29 2 *          | 2096-03-01T00:00:00Z | 2104-02-29T00:00:00Z",
        "0 12 13 * FRI       | 2027-01-02T00:00:00Z | 2027-01-08T12:00:00Z",
        "0 0 * * 7           | 2027-01-01T00:00:00Z | 2027-01-03T00:00:00Z",
        "*/10 * * * * *      | 2027-01-01T00:00:01Z | 2027-01-01T00:00:10Z",
        "59 23 31 DEC *      | 2027-01-01T00:00:00Z | 2027-12-31T23:59:00Z",
        "@hourly             | 2027-01-01T00:00:00Z | 2027-01-01T01:00:00Z",
        "5-20/5,50 3 * * *   | 2027-01-01T03:15:30Z | 2027-01-01T03:20:00Z"})
    void findsTheNextTime(String cron, String after, String expected) {
        assertThat(fires(cron, after, UTC, 1)).containsExactly(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "* * * *", "60 * * * *", "* 24 * * *", "* * 0 * *", "* * * 13 *", "* * * * 8", "5-1 * * * *", "*/0 * * * *", "a * * * *", "1,,2 * * * *", "* * * * * * *"})
    void refusesWhatItCannotRead(String cron) {
        assertThatThrownBy(() -> CronExpression.parse(cron)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void thirtiethOfFebruaryNeverFires() {
        assertThat(CronExpression.parse("0 0 30 2 *").next(Instant.parse("2027-01-01T00:00:00Z"), UTC)).isEmpty();
    }

    // Berlin 2027: on 28 March 02:00 becomes 03:00 (01:00Z); on 31 October 03:00 becomes 02:00 (01:00Z).

    @Test
    void aNamedTimeThatDoesNotExistFiresWhenTheClockJumps() {
        assertThat(fires("30 2 * * *", "2027-03-27T12:00:00Z", BERLIN, 2)).containsExactly("2027-03-28T01:00:00Z", "2027-03-29T00:30:00Z");
    }

    @Test
    void severalMissingTimesCollapseIntoOne() {
        assertThat(fires("*/20 2,3 * * *", "2027-03-27T12:00:00Z", BERLIN, 3)).containsExactly("2027-03-28T01:00:00Z", "2027-03-28T01:20:00Z", "2027-03-28T01:40:00Z");
    }

    @Test
    void aNamedTimeThatHappensTwiceFiresOnce() {
        assertThat(fires("30 2 * * *", "2027-10-30T12:00:00Z", BERLIN, 2)).containsExactly("2027-10-31T00:30:00Z", "2027-11-01T01:30:00Z");
    }

    @Test
    void anIntervalJobFollowsElapsedTimeThroughBothChanges() {
        assertThat(fires("*/30 * * * *", "2027-03-28T00:30:00Z", BERLIN, 2)).containsExactly("2027-03-28T01:00:00Z", "2027-03-28T01:30:00Z");
        assertThat(fires("*/30 * * * *", "2027-10-30T23:45:00Z", BERLIN, 5))
                .containsExactly("2027-10-31T00:00:00Z", "2027-10-31T00:30:00Z", "2027-10-31T01:00:00Z", "2027-10-31T01:30:00Z", "2027-10-31T02:00:00Z");
    }

    @Test
    void dailyJobsFireOncePerLocalDayInEveryZone() {
        for (String z : List.of("Europe/Berlin", "America/New_York", "Australia/Lord_Howe", "America/Sao_Paulo", "Asia/Kolkata", "Africa/Cairo")) {
            ZoneId zone = ZoneId.of(z);
            for (int hour : new int[] {0, 1, 2, 3}) {
                CronExpression c = CronExpression.parse("15 " + hour + " * * *");
                Instant t = Instant.parse("2026-01-01T12:00:00Z"), end = Instant.parse("2027-01-01T12:00:00Z");
                List<java.time.LocalDate> days = new ArrayList<>();
                while ((t = c.next(t, zone).orElseThrow()).isBefore(end)) days.add(t.atZone(zone).toLocalDate());
                assertThat(days).as(z + " at " + hour).doesNotHaveDuplicates().hasSize(365);
            }
        }
    }

    /** The jumping search must agree with the slow, obvious one: look at every minute. */
    @Test
    void agreesWithLookingAtEveryMinute() {
        Random r = new Random(18);
        for (int n = 0; n < 300; n++) {
            String cron = field(r, 0, 59) + " " + field(r, 0, 23) + " " + field(r, 1, 28) + " * " + field(r, 0, 6);
            CronExpression c = CronExpression.parse(cron);
            Instant after = Instant.parse("2027-01-01T00:00:00Z").plusSeconds(r.nextInt(300 * 86_400));
            Instant found = c.next(after, UTC).orElseThrow();
            ZonedDateTime m = after.atZone(UTC).withSecond(0).plusMinutes(1);
            while (!matches(cron, m.toLocalDateTime())) m = m.plusMinutes(1);
            assertThat(found).as(cron + " after " + after).isEqualTo(m.toInstant());
        }
    }

    private static String field(Random r, int min, int max) {
        int a = min + r.nextInt(max - min + 1), b = a + r.nextInt(max - a + 1);
        return switch (r.nextInt(5)) { case 0, 1 -> "*"; case 2 -> "" + a; case 3 -> a + "-" + b; default -> a + "," + b; };
    }

    private static boolean matches(String cron, LocalDateTime t) {
        String[] f = cron.split(" ");
        boolean dom = allows(f[2], t.getDayOfMonth()), dow = allows(f[4], t.getDayOfWeek().getValue() % 7);
        boolean day = f[2].equals("*") || f[4].equals("*") ? dom && dow : dom || dow;
        return allows(f[0], t.getMinute()) && allows(f[1], t.getHour()) && day;
    }

    private static boolean allows(String field, int v) {
        if (field.equals("*")) return true;
        if (field.contains("-")) { String[] p = field.split("-"); return v >= Integer.parseInt(p[0]) && v <= Integer.parseInt(p[1]); }
        return List.of(field.split(",")).contains("" + v);
    }

    @Test
    void alwaysMovesForward() {
        Random r = new Random(7);
        for (int n = 0; n < 2_000; n++) {
            CronExpression c = CronExpression.parse(field(r, 0, 59) + " " + field(r, 0, 23) + " * * *");
            Instant a = Instant.parse("2027-10-30T00:00:00Z").plusSeconds(r.nextInt(2 * 86_400));
            Instant next = c.next(a, BERLIN).orElseThrow();
            assertThat(next).isAfter(a);
            assertThat(Duration.between(a, next)).isLessThanOrEqualTo(Duration.ofHours(25));
        }
    }
}
