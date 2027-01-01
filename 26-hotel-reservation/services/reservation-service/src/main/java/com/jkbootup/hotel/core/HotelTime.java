package com.jkbootup.hotel.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

/** Dates and deadlines as the front desk sees them, in the hotel's own zone. The guest's zone and the server's zone never matter. */
public record HotelTime(ZoneId zone, LocalTime checkInTime) {
    /** Until six in the morning the desk still works on the night before: a guest who arrives at one o'clock has a room for that night. */
    public static final int DAY_STARTS_AT = 6;

    public LocalDate businessDate(Instant now) { return now.atZone(zone).toLocalDateTime().minusHours(DAY_STARTS_AT).toLocalDate(); }

    /**
     * The last moment of free cancellation: check-in time, some days before. Days are subtracted, not hours, because the guest was
     * promised "3 p.m., two days before". Over a clock change those two days last 47 or 49 hours.
     */
    public Instant cancelBy(Stay stay, int daysBefore) { return stay.checkIn().minusDays(daysBefore).atTime(checkInTime).atZone(zone).toInstant(); }
}
