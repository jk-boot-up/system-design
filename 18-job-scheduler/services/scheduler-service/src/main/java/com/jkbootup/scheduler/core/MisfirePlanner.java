package com.jkbootup.scheduler.core;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Turns "this job was due at T and it is now N" into the runs to create and the next time to wait for.
 *
 * <p>In normal operation N is a few milliseconds after T and the answer is one run. After an outage there may be many missed times; the policy decides.
 * The function is pure, so a node that takes over a shard gets the same answer the dead node would have given.
 */
public final class MisfirePlanner {
    /** A job that fires every second and was off for months: stop counting one by one and look only at the last day. */
    static final int COUNT_LIMIT = 100_000;

    /**
     * @param fires   nominal times that get a run, oldest first
     * @param dropped fire times that get no run (a lower bound for very long outages)
     * @param lastDropped the latest dropped time, so that the skip can be recorded where a person will look for it
     * @param next    the fire time to wait for; empty when the schedule is finished
     */
    public record Plan(List<Instant> fires, int dropped, Instant lastDropped, Optional<Instant> next) {}

    private MisfirePlanner() {}

    public static Plan plan(Schedule schedule, Instant due, Instant now, MisfirePolicy policy, Duration grace, int maxCatchUp) {
        int keep = Math.max(1, maxCatchUp);
        ArrayDeque<Instant> late = new ArrayDeque<>(), onTime = new ArrayDeque<>();
        Instant evicted = null;
        int lateCount = 0, seen = 0;
        Instant lateFrom = now.minus(grace);
        Optional<Instant> t = Optional.of(due);
        while (t.isPresent() && !t.get().isAfter(now)) {
            Instant at = t.get();
            if (at.isBefore(lateFrom)) {
                lateCount++;
                late.addLast(at);
                if (late.size() > keep) evicted = late.removeFirst();
            } else {
                onTime.addLast(at);
            }
            if (++seen == COUNT_LIMIT) {
                Optional<Instant> jump = schedule.next(now.minus(Duration.ofDays(1)));
                if (jump.isPresent() && jump.get().isAfter(at) && !jump.get().isAfter(now)) { t = jump; continue; }
            }
            t = schedule.next(at);
        }
        List<Instant> fires = new ArrayList<>();
        switch (policy) {
            case FIRE_ALL -> fires.addAll(late);
            // A time that is still inside the grace period runs anyway, and it brings the state up to date.
            case FIRE_ONCE -> { if (onTime.isEmpty() && !late.isEmpty()) fires.add(late.getLast()); }
            case SKIP -> { }
        }
        int dropped = lateCount - fires.size();
        Instant lastDropped = dropped == 0 ? null : lastDropped(late, fires, evicted);
        fires.addAll(onTime);
        return new Plan(List.copyOf(fires), dropped, lastDropped, t);
    }

    private static Instant lastDropped(ArrayDeque<Instant> late, List<Instant> fires, Instant evicted) {
        Instant last = evicted;                                      // older than everything that was kept
        for (Instant i : late) if (!fires.contains(i)) last = i;
        return last;
    }
}
