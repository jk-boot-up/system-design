package com.jkbootup.notify.core;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;

/** A daily do-not-disturb window in the user's time zone; it may cross midnight (22:00-07:00). start == end means no window. */
public record QuietHours(LocalTime start, LocalTime end, ZoneId zone) {
    public boolean active() { return start != null && end != null && !start.equals(end); }

    public boolean contains(Instant at) {
        if (!active()) return false;
        LocalTime t = at.atZone(zone).toLocalTime();
        return start.isBefore(end) ? !t.isBefore(start) && t.isBefore(end) : !t.isBefore(start) || t.isBefore(end);
    }

    /** The first instant at or after {@code at} that is outside the window (the window's end, in the user's zone, DST-safe). */
    public Instant nextAllowed(Instant at) {
        if (!contains(at)) return at;
        var local = at.atZone(zone);
        LocalDateTime candidate = local.toLocalDate().atTime(end);
        if (!candidate.atZone(zone).toInstant().isAfter(at)) candidate = candidate.plusDays(1);
        return candidate.atZone(zone).toInstant();
    }
}
