package com.jkbootup.scheduler.core;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * A cron expression with five fields (minute hour day-of-month month day-of-week) or six (seconds in front).
 *
 * <p>Every field is a bit mask, so "the next allowed value" is one shift and one count of trailing zeros. The search jumps from field to field and
 * never walks second by second.
 *
 * <p>Daylight saving time is where cron implementations differ, so the rule is written down here and tested:
 * <ul>
 *   <li>If the hour field allows all 24 hours, the job is an <em>interval</em> job: it follows elapsed time. In the hour that happens twice it
 *       fires in both passes; in the hour that does not exist it does not fire, because no time passes there.</li>
 *   <li>Otherwise it is a <em>wall-clock</em> job: people expect it once per named time. In the hour that happens twice it fires in the earlier pass
 *       only; a time that does not exist fires at the moment the clock jumps, and several such times collapse into one.</li>
 * </ul>
 */
public final class CronExpression {
    private static final Map<String, String> MACROS = Map.of("@hourly", "0 * * * *", "@daily", "0 0 * * *", "@weekly", "0 0 * * 0",
            "@monthly", "0 0 1 * *", "@yearly", "0 0 1 1 *");
    private static final List<String> MONTHS = List.of("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC");
    private static final List<String> DAYS = List.of("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT");
    /** 29 February can be eight years away (2096 to 2104). Beyond that an expression such as "30 February" never fires. */
    private static final int YEARS_AHEAD = 9;

    private final String text;
    private final long seconds, minutes, hours, months, daysOfWeek;
    private final long daysOfMonth;
    private final boolean lastDayOfMonth, anyDayOfMonth, anyDayOfWeek;

    private CronExpression(String text, String[] f) {
        this.text = text;
        seconds = mask(f[0], 0, 59, List.of(), "seconds");
        minutes = mask(f[1], 0, 59, List.of(), "minute");
        hours = mask(f[2], 0, 23, List.of(), "hour");
        lastDayOfMonth = f[3].equals("L");
        anyDayOfMonth = f[3].startsWith("*") || f[3].equals("?");
        daysOfMonth = lastDayOfMonth ? 0 : mask(f[3], 1, 31, List.of(), "day of month");
        months = mask(f[4], 1, 12, MONTHS, "month");
        anyDayOfWeek = f[5].startsWith("*") || f[5].equals("?");
        long dow = mask(f[5], 0, 7, DAYS, "day of week");
        daysOfWeek = (dow | dow >>> 7) & 0x7F;                       // 7 is a second name for Sunday
    }

    public static CronExpression parse(String expression) {
        String text = expression == null ? "" : expression.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
        String full = MACROS.getOrDefault(text.toLowerCase(Locale.ROOT), text);
        String[] f = full.split(" ");
        if (f.length == 5) f = ("0 " + full).split(" ");
        if (f.length != 6) throw new IllegalArgumentException("a cron expression has 5 fields, or 6 with seconds in front");
        return new CronExpression(expression.trim(), f);
    }

    private static long mask(String field, int min, int max, List<String> names, String what) {
        long mask = 0;
        for (String part : field.split(",", -1)) {
            String[] step = part.split("/", -1);
            if (step.length > 2) throw bad(what, field);
            int by = step.length == 2 ? number(step[1], List.of(), what, field) : 1;
            if (by < 1) throw bad(what, field);
            int from, to;
            if (step[0].equals("*") || step[0].equals("?")) {
                from = min;
                to = names == DAYS ? 6 : max;                        // "*" must not count Sunday twice
            } else {
                String[] range = step[0].split("-", -1);
                if (range.length > 2) throw bad(what, field);
                from = number(range[0], names, what, field);
                to = range.length == 2 ? number(range[1], names, what, field) : step.length == 2 ? max : from;
            }
            if (from < min || to > max || from > to) throw bad(what, field);
            for (int v = from; v <= to; v += by) mask |= 1L << v;
        }
        return mask;
    }

    private static int number(String s, List<String> names, String what, String field) {
        int named = names.indexOf(s);
        if (named >= 0) return names == MONTHS ? named + 1 : named;
        if (!s.matches("\\d{1,2}")) throw bad(what, field);
        return Integer.parseInt(s);
    }

    private static IllegalArgumentException bad(String what, String field) {
        return new IllegalArgumentException("bad " + what + " field '" + field + "'");
    }

    /** The first fire time strictly after {@code after}, or empty when the expression never fires again. */
    public Optional<Instant> next(Instant after, ZoneId zone) {
        ZoneRules rules = zone.getRules();
        try {
            return hours == (1L << 24) - 1 ? nextInterval(after, rules) : nextWallClock(after, rules);
        } catch (DateTimeException tooFar) {
            return Optional.empty();
        }
    }

    private Optional<Instant> nextInterval(Instant after, ZoneRules rules) {
        Instant from = after.truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);
        Instant limit = from.atOffset(ZoneOffset.UTC).plusYears(YEARS_AHEAD).toInstant();
        // Inside one offset period local time and real time run in step, so search there and start again after each change of offset.
        while (from.isBefore(limit)) {
            ZoneOffset offset = rules.getOffset(from);
            LocalDateTime local = nextLocal(LocalDateTime.ofInstant(from, offset));
            ZoneOffsetTransition change = rules.nextTransition(from);
            Instant hit = local == null ? null : local.toInstant(offset);
            if (hit != null && (change == null || hit.isBefore(change.getInstant()))) return Optional.of(hit);
            if (change == null) return Optional.empty();
            from = change.getInstant();
        }
        return Optional.empty();
    }

    private Optional<Instant> nextWallClock(Instant after, ZoneRules rules) {
        LocalDateTime from = LocalDateTime.ofInstant(after, rules.getOffset(after)).truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);
        while (true) {
            LocalDateTime local = nextLocal(from);
            if (local == null) return Optional.empty();
            Instant hit = instantOf(local, rules);
            if (hit.isAfter(after)) return Optional.of(hit);         // false in the repeated hour: that name was already used in the earlier pass
            from = local.plusSeconds(1);
        }
    }

    private static Instant instantOf(LocalDateTime local, ZoneRules rules) {
        List<ZoneOffset> offsets = rules.getValidOffsets(local);
        return offsets.isEmpty() ? rules.getTransition(local).getInstant() : local.toInstant(offsets.getFirst());
    }

    /** The first matching local date and time at or after {@code from}; null when there is none in the years ahead. */
    private LocalDateTime nextLocal(LocalDateTime from) {
        int lastYear = from.getYear() + YEARS_AHEAD;
        LocalDate day = from.toLocalDate();
        LocalTime time = nextTime(from.toLocalTime());
        if (time == null) {
            day = day.plusDays(1);
            time = nextTime(LocalTime.MIDNIGHT);
        }
        LocalDate start = day;
        while (day.getYear() <= lastYear) {
            int month = nextBit(months, day.getMonthValue());
            if (month < 0) { day = LocalDate.of(day.getYear() + 1, 1, 1); continue; }
            if (month != day.getMonthValue()) day = LocalDate.of(day.getYear(), month, 1);
            YearMonth ym = YearMonth.from(day);
            for (int d = day.getDayOfMonth(); d <= ym.lengthOfMonth(); d++) {
                LocalDate candidate = ym.atDay(d);
                if (matches(candidate)) return candidate.atTime(candidate.equals(start) ? time : nextTime(LocalTime.MIDNIGHT));
            }
            day = ym.plusMonths(1).atDay(1);
        }
        return null;
    }

    private boolean matches(LocalDate d) {
        boolean dom = lastDayOfMonth ? d.getDayOfMonth() == d.lengthOfMonth() : (daysOfMonth >>> d.getDayOfMonth() & 1) == 1;
        boolean dow = (daysOfWeek >>> d.getDayOfWeek().getValue() % 7 & 1) == 1;
        // The old cron rule: when both day fields are restricted, either one is enough ("the 13th, and every Friday").
        return anyDayOfMonth || anyDayOfWeek ? dom && dow : dom || dow;
    }

    private LocalTime nextTime(LocalTime t) {
        int h = nextBit(hours, t.getHour());
        if (h < 0) return null;
        if (h > t.getHour()) return LocalTime.of(h, nextBit(minutes, 0), nextBit(seconds, 0));
        int m = nextBit(minutes, t.getMinute());
        if (m == t.getMinute()) {
            int s = nextBit(seconds, t.getSecond());
            if (s >= 0) return LocalTime.of(h, m, s);
            m = nextBit(minutes, m + 1);
        }
        if (m >= 0) return LocalTime.of(h, m, nextBit(seconds, 0));
        h = nextBit(hours, h + 1);
        return h < 0 ? null : LocalTime.of(h, nextBit(minutes, 0), nextBit(seconds, 0));
    }

    private static int nextBit(long mask, int from) {
        long rest = from > 63 ? 0 : mask >>> from;
        return rest == 0 ? -1 : from + Long.numberOfTrailingZeros(rest);
    }

    @Override public String toString() { return text; }
}
