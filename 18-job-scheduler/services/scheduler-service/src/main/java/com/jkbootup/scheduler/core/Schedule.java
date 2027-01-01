package com.jkbootup.scheduler.core;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

/** When a job fires. The rest of the code only asks for "the next time after this one". */
public sealed interface Schedule {
    Optional<Instant> next(Instant after);

    record Cron(CronExpression expression, ZoneId zone) implements Schedule {
        @Override public Optional<Instant> next(Instant after) { return expression.next(after, zone); }
    }

    record Once(Instant at) implements Schedule {
        @Override public Optional<Instant> next(Instant after) { return at.isAfter(after) ? Optional.of(at) : Optional.empty(); }
    }

    /** Fires only when somebody asks for a run. */
    record Manual() implements Schedule {
        @Override public Optional<Instant> next(Instant after) { return Optional.empty(); }
    }

    static Schedule of(String cron, String zone, Instant runAt) {
        if (cron != null) return new Cron(CronExpression.parse(cron), ZoneId.of(zone));
        return runAt != null ? new Once(runAt) : new Manual();
    }
}
