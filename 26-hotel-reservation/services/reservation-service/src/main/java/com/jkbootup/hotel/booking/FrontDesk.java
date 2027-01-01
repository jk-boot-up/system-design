package com.jkbootup.hotel.booking;

import com.jkbootup.hotel.ApiException;
import com.jkbootup.hotel.core.HotelTime;
import com.jkbootup.hotel.core.RoomPlanner;
import com.jkbootup.hotel.core.Status;
import com.jkbootup.hotel.core.Stay;
import com.jkbootup.hotel.events.Outbox;
import com.jkbootup.hotel.inventory.NightCounters;
import com.jkbootup.hotel.search.AvailabilityCache;
import com.jkbootup.hotel.store.Catalogue;
import com.jkbootup.hotel.store.Reservations;
import com.jkbootup.hotel.store.Reservations.Reservation;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Arrival, departure and guests who never come. Here a count becomes a room with a number, as late as possible. */
@Service
public class FrontDesk {
    public record Arrival(Reservation reservation, List<String> rooms) {}

    private final TransactionTemplate tx;
    private final Reservations store;
    private final Catalogue catalogue;
    private final NightCounters counters;
    private final AvailabilityCache cache;
    private final Outbox outbox;
    private final Clock clock;

    FrontDesk(TransactionTemplate tx, Reservations store, Catalogue catalogue, NightCounters counters, AvailabilityCache cache, Outbox outbox, Clock clock) {
        this.tx = tx;
        this.store = store;
        this.catalogue = catalogue;
        this.counters = counters;
        this.cache = cache;
        this.outbox = outbox;
        this.clock = clock;
    }

    private HotelTime time(Reservation r) { return catalogue.offer(r.roomTypeId()).hotel().time(); }

    private static ApiException unknown() { return new ApiException(404, "RESERVATION_NOT_FOUND", "there is no such reservation"); }

    /** Gives the guest a room, or records that there is none: with overbooking on, that is a possible day, not an error of the program. */
    public Arrival checkIn(UUID id) {
        Arrival a = tx.execute(s -> {
            Reservation r = store.lock(id).orElseThrow(FrontDesk::unknown);
            if (r.status() == Status.CHECKED_IN || r.status() == Status.WALKED) return new Arrival(r, store.roomNumbers(id));
            if (r.status() != Status.CONFIRMED) throw new ApiException(409, "NOT_CONFIRMED", "the reservation is " + r.status());
            Instant now = clock.instant();
            LocalDate today = time(r).businessDate(now);
            if (today.isBefore(r.stay().checkIn()) || !today.isBefore(r.stay().checkOut())) throw new ApiException(409, "NOT_THE_DAY", "at the hotel it is " + today);
            store.lockFrontDesk(r.roomTypeId());
            List<Long> free = store.freeRooms(r.roomTypeId(), today, r.stay().checkOut(), r.rooms());
            if (free.size() < r.rooms()) {
                store.move(r, Status.WALKED, r.expiresAt(), now);
                store.oweRefund(id, r.totalCents());
                outbox.add("GuestWalked", r, now);
                counters.move(r.roomTypeId(), r.stay().nightsFrom(today), 0, -r.rooms());
            } else {
                for (long room : free) store.assign(id, room, today, r.stay().checkOut());
                store.move(r, Status.CHECKED_IN, r.expiresAt(), now);
            }
            return new Arrival(store.find(id).orElseThrow(), store.roomNumbers(id));
        });
        cache.forget(a.reservation.roomTypeId(), a.reservation.stay().nights());
        return a;
    }

    /** Nights after an early departure go back on sale at once. */
    public Reservation checkOut(UUID id) {
        Reservation r = tx.execute(s -> {
            Reservation x = store.lock(id).orElseThrow(FrontDesk::unknown);
            if (x.status() == Status.CHECKED_OUT) return x;
            if (x.status() != Status.CHECKED_IN) throw new ApiException(409, "NOT_IN_THE_HOUSE", "the reservation is " + x.status());
            Instant now = clock.instant();
            LocalDate today = time(x).businessDate(now);
            store.move(x, Status.CHECKED_OUT, x.expiresAt(), now);
            store.leaveRooms(id, today);
            counters.move(x.roomTypeId(), x.stay().nightsFrom(today), 0, -x.rooms());
            return x;
        });
        cache.forget(r.roomTypeId(), r.stay().nights());
        return store.find(id).orElseThrow();
    }

    /** The night audit: whoever has not arrived when the hotel's day ends is a no-show. The night that passed stays sold; the later ones are freed. */
    public int nightAudit(int max) {
        int n = 0;
        for (UUID id : store.neverArrived(clock.instant(), HotelTime.DAY_STARTS_AT, max)) {
            Reservation gone = tx.execute(s -> {
                Reservation r = store.lock(id).orElseThrow();
                Instant now = clock.instant();
                LocalDate today = time(r).businessDate(now);
                if (r.status() != Status.CONFIRMED || !r.stay().checkIn().isBefore(today)) return null;
                store.move(r, Status.NO_SHOW, r.expiresAt(), now);
                outbox.add("GuestDidNotArrive", r, now);
                counters.move(r.roomTypeId(), r.stay().nightsFrom(today), 0, -r.rooms());
                return r;
            });
            if (gone != null) { n++; cache.forget(gone.roomTypeId(), gone.stay().nights()); }
        }
        return n;
    }

    /** @param peak most rooms needed on one night; @param walks reservations without a room if everybody arrives */
    public record RoomPlan(int rooms, int peak, Map<String, Integer> given, List<String> walks) {}

    /** A preview for the staff. Nothing is written: promising rooms early is what creates gaps nobody can sell. */
    public RoomPlan plan(long roomType, LocalDate from, LocalDate to) {
        int rooms = catalogue.offer(roomType).roomType().rooms();
        Map<String, Stay> stays = new LinkedHashMap<>();
        for (Reservation r : store.upcoming(roomType, from, to)) for (int i = 1; i <= r.rooms(); i++) stays.put(r.id() + "/" + i, r.stay());
        RoomPlanner.Plan<String> p = RoomPlanner.plan(stays, rooms);
        return new RoomPlan(rooms, RoomPlanner.peak(stays.values()), p.rooms(), p.walked());
    }
}
