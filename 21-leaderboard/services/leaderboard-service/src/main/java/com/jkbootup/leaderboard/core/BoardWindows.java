package com.jkbootup.leaderboard.core;

import com.jkbootup.leaderboard.core.BoardWindow.Kind;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which boards a moment belongs to: its day, its ISO week and its season of 28 days, all in UTC.
 *
 * <p>There is no "reset at midnight". At midnight the function returns another name, the first score creates that board, and the old one stays as it
 * was. A reset job would have to run at the busiest second, exactly once, on one node; a name needs nothing.
 */
public final class BoardWindows {
    /** A Monday, so a season always holds four whole weeks. */
    static final LocalDate SEASON_ZERO = LocalDate.of(2026, 1, 5);
    static final int SEASON_DAYS = 28;
    private static final Pattern DAILY = Pattern.compile("daily-(\\d{4}-\\d{2}-\\d{2})");
    private static final Pattern WEEKLY = Pattern.compile("weekly-(\\d{4})-W(\\d{2})");
    private static final Pattern SEASON = Pattern.compile("season-(\\d{1,4})");

    private BoardWindows() {}

    public static List<BoardWindow> at(Instant t) { return List.of(at(Kind.DAILY, t), at(Kind.WEEKLY, t), at(Kind.SEASON, t)); }

    public static BoardWindow at(Kind kind, Instant t) {
        LocalDate day = t.atOffset(ZoneOffset.UTC).toLocalDate();
        return switch (kind) {
            case DAILY -> window(kind, "daily-" + day, day, 1);
            case WEEKLY -> {
                LocalDate monday = day.minusDays(day.getDayOfWeek().getValue() - 1L);
                yield window(kind, "weekly-%d-W%02d".formatted(day.get(IsoFields.WEEK_BASED_YEAR), day.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)), monday, 7);
            }
            case SEASON -> {
                long n = Math.floorDiv(ChronoUnit.DAYS.between(SEASON_ZERO, day), SEASON_DAYS);
                if (n < 0) throw new IllegalArgumentException("before the first season: " + t);
                yield season(n);
            }
        };
    }

    /** "daily", "weekly" and "season" mean the board that is open now; a full id means exactly that board. */
    public static Optional<BoardWindow> parse(String name, Instant now) {
        for (Kind k : Kind.values()) if (k.name().equalsIgnoreCase(name)) return Optional.of(at(k, now));
        try {
            Matcher m = DAILY.matcher(name);
            if (m.matches()) return Optional.of(at(Kind.DAILY, LocalDate.parse(m.group(1)).atStartOfDay().toInstant(ZoneOffset.UTC)));
            m = SEASON.matcher(name);
            if (m.matches()) return Optional.of(season(Long.parseLong(m.group(1))));
            m = WEEKLY.matcher(name);
            if (m.matches()) {
                // 4 January is always in week 1 of its ISO year.
                LocalDate inWeek = LocalDate.of(Integer.parseInt(m.group(1)), 1, 4).plusWeeks(Integer.parseInt(m.group(2)) - 1L);
                BoardWindow w = at(Kind.WEEKLY, inWeek.atStartOfDay().toInstant(ZoneOffset.UTC));
                return w.id().equals(name) ? Optional.of(w) : Optional.empty();      // week 53 of a year with 52 weeks, week 00
            }
        } catch (DateTimeException e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private static BoardWindow season(long n) { return window(Kind.SEASON, "season-" + n, SEASON_ZERO.plusDays(n * SEASON_DAYS), SEASON_DAYS); }

    private static BoardWindow window(Kind kind, String id, LocalDate from, int days) {
        return new BoardWindow(kind, id, from.atStartOfDay().toInstant(ZoneOffset.UTC), from.plusDays(days).atStartOfDay().toInstant(ZoneOffset.UTC));
    }
}
