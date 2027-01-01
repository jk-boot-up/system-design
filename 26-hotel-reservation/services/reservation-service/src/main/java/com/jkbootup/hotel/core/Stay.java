package com.jkbootup.hotel.core;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * The nights from check-in up to, but not including, check-out.
 *
 * <p>The half-open range is what makes "leaves on the 5th, arrives on the 5th" no conflict. The nights come out in date order, and every
 * writer locks them in that order: two overlapping stays can then wait for each other, but never in a circle.
 */
public record Stay(LocalDate checkIn, LocalDate checkOut) {
    public Stay {
        if (!checkOut.isAfter(checkIn)) throw new IllegalArgumentException("check-out must be after check-in");
    }

    public int length() { return (int) ChronoUnit.DAYS.between(checkIn, checkOut); }

    public List<LocalDate> nights() { return checkIn.datesUntil(checkOut).toList(); }

    /** The nights from {@code date} on: what is given back when a guest leaves early or never arrives. */
    public List<LocalDate> nightsFrom(LocalDate date) { return checkIn.datesUntil(checkOut).filter(n -> !n.isBefore(date)).toList(); }

    public boolean overlaps(Stay other) { return checkIn.isBefore(other.checkOut) && other.checkIn.isBefore(checkOut); }
}
