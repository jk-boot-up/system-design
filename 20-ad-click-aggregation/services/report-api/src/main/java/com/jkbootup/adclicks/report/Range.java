package com.jkbootup.adclicks.report;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** A range of whole minutes or hours, the end not included. */
record Range(Instant from, Instant to, ChronoUnit step) {
    private static final Duration MOST_MINUTES = Duration.ofDays(2), MOST_HOURS = Duration.ofDays(93);

    static Range of(Instant from, Instant to, String step) {
        ChronoUnit unit = switch (step) {
            case "minute" -> ChronoUnit.MINUTES;
            case "hour" -> ChronoUnit.HOURS;
            default -> throw new Problems.BadRequest("step is minute or hour");
        };
        if (!from.truncatedTo(unit).equals(from) || !to.truncatedTo(unit).equals(to)) throw new Problems.BadRequest("from and to must be whole " + step + "s");
        if (!from.isBefore(to)) throw new Problems.BadRequest("from must be before to");
        Duration most = unit == ChronoUnit.MINUTES ? MOST_MINUTES : MOST_HOURS;
        if (Duration.between(from, to).compareTo(most) > 0) throw new Problems.BadRequest("at most " + most.toDays() + " days in steps of one " + step);
        return new Range(from, to, unit);
    }
}
