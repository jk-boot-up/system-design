package com.jkbootup.hotel.events;

import com.jkbootup.hotel.store.Reservations;
import com.jkbootup.hotel.store.Reservations.Reservation;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Writes events in the transaction that made them true: a rolled-back change has no event, and a committed one always has. */
@Component
public class Outbox {
    private final Reservations store;
    private final JsonMapper json;

    Outbox(Reservations store, JsonMapper json) { this.store = store; this.json = json; }

    public void add(String type, Reservation r, Instant now) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("reservationId", r.id().toString());
        p.put("guest", r.guest());
        p.put("hotelId", r.hotelId());
        p.put("roomTypeId", r.roomTypeId());
        p.put("checkIn", r.stay().checkIn().toString());
        p.put("checkOut", r.stay().checkOut().toString());
        p.put("rooms", r.rooms());
        p.put("totalCents", r.totalCents());
        p.put("currency", r.currency());
        store.event(type, r, json.writeValueAsString(p), now);
    }
}
