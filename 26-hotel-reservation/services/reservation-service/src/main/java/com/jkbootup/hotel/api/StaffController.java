package com.jkbootup.hotel.api;

import com.jkbootup.hotel.ApiException;
import com.jkbootup.hotel.HotelProperties;
import com.jkbootup.hotel.api.GuestController.ReservationView;
import com.jkbootup.hotel.booking.FrontDesk;
import com.jkbootup.hotel.core.Overbooking;
import com.jkbootup.hotel.search.AvailabilityCache;
import com.jkbootup.hotel.store.Catalogue;
import com.jkbootup.hotel.store.Catalogue.Hotel;
import com.jkbootup.hotel.store.Catalogue.Night;
import com.jkbootup.hotel.store.Catalogue.RoomType;
import com.jkbootup.hotel.store.Reservations;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/staff")
class StaffController {
    record NewHotel(String name, String city, String zone, String currency) {}
    record NewRoomType(String name, Integer sleeps, Integer rooms, Integer overbookPct, Long basePriceCents, Integer weekendPct) {}
    record ChangeNights(LocalDate from, LocalDate to, Integer rooms, Integer overbookPct, Long priceCents) {}
    record ArrivalView(ReservationView reservation, List<String> rooms) {}

    private final Catalogue catalogue;
    private final FrontDesk desk;
    private final Reservations store;
    private final AvailabilityCache cache;
    private final HotelProperties props;
    private final Callers callers;
    private final Clock clock;

    StaffController(Catalogue catalogue, FrontDesk desk, Reservations store, AvailabilityCache cache, HotelProperties props, Callers callers, Clock clock) {
        this.catalogue = catalogue;
        this.desk = desk;
        this.store = store;
        this.cache = cache;
        this.props = props;
        this.callers = callers;
        this.clock = clock;
    }

    private static void check(boolean ok, String message) { if (!ok) throw new ApiException(400, "INVALID_REQUEST", message); }
    private static boolean text(String s) { return s != null && !s.isBlank() && s.length() <= 80; }

    @PostMapping("/hotels") @ResponseStatus(HttpStatus.CREATED)
    Hotel hotel(HttpServletRequest req, @RequestBody NewHotel r) {
        callers.staff(req);
        check(text(r.name) && text(r.city) && r.currency != null && r.currency.matches("[A-Z]{3}"), "name, city and a three-letter currency are required");
        ZoneId zone;
        try { zone = ZoneId.of(String.valueOf(r.zone)); } catch (DateTimeException e) { throw new ApiException(400, "INVALID_ZONE", "zone is a name such as Europe/Berlin"); }
        check(zone.getId().contains("/"), "zone is a name such as Europe/Berlin; an offset would be wrong for half of the year");
        return catalogue.createHotel(r.name.strip(), r.city.strip(), zone, r.currency);
    }

    @PostMapping("/hotels/{id}/room-types") @ResponseStatus(HttpStatus.CREATED)
    RoomType roomType(HttpServletRequest req, @PathVariable long id, @RequestBody NewRoomType r) {
        callers.staff(req);
        check(text(r.name) && r.sleeps != null && r.sleeps >= 1 && r.sleeps <= 12 && r.rooms != null && r.rooms >= 1 && r.rooms <= 2000 && r.basePriceCents != null && r.basePriceCents > 0 && r.basePriceCents < 100_000_000, "name, sleeps, rooms and basePriceCents are required");
        int over = r.overbookPct == null ? 0 : r.overbookPct, weekend = r.weekendPct == null ? 0 : r.weekendPct;
        check(over >= 0 && over <= 30 && weekend >= -50 && weekend <= 200, "overbookPct from 0 to 30, weekendPct from -50 to 200");
        Hotel h = catalogue.hotel(id);
        return catalogue.createRoomType(h, r.name.strip(), r.sleeps, r.rooms, over, r.basePriceCents, weekend, props.horizonDays());
    }

    /** Rooms closed for repair, a trade fair at another price, or less overbooking. */
    @PutMapping("/room-types/{id}/nights")
    Map<String, Integer> nights(HttpServletRequest req, @PathVariable long id, @RequestBody ChangeNights r) {
        callers.staff(req);
        check(r.from != null && r.to != null && r.to.isAfter(r.from) && !r.from.plusDays(366).isBefore(r.to), "from and to are required, at most 366 nights");
        check(r.rooms != null && r.rooms >= 0 && r.rooms <= 2000 && r.overbookPct != null && r.overbookPct >= 0 && r.overbookPct <= 30 && (r.priceCents == null || r.priceCents > 0), "rooms, overbookPct from 0 to 30, and a positive price");
        try {
            int n = catalogue.changeNights(id, r.from, r.to, r.rooms, r.overbookPct, r.priceCents);
            cache.forget(id, r.from.datesUntil(r.to).toList());
            return Map.of("nights", n);
        } catch (DataIntegrityViolationException e) { throw new ApiException(409, "ALREADY_SOLD", "on at least one night more rooms are taken than the new limit allows"); }
    }

    @GetMapping("/room-types/{id}/nights")
    List<Night> counters(HttpServletRequest req, @PathVariable long id, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        callers.staff(req);
        return catalogue.nights(id, from, to);
    }

    @PostMapping("/reservations/{id}/check-in")
    ArrivalView checkIn(HttpServletRequest req, @PathVariable UUID id) {
        callers.staff(req);
        var a = desk.checkIn(id);
        return new ArrivalView(ReservationView.of(a.reservation()), a.rooms());
    }

    @PostMapping("/reservations/{id}/check-out")
    ReservationView checkOut(HttpServletRequest req, @PathVariable UUID id) { callers.staff(req); return ReservationView.of(desk.checkOut(id)); }

    @GetMapping("/room-types/{id}/room-plan")
    FrontDesk.RoomPlan plan(HttpServletRequest req, @PathVariable long id, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        callers.staff(req);
        check(to.isAfter(from) && !from.plusDays(62).isBefore(to), "from one to 62 nights");
        return desk.plan(id, from, to);
    }

    @GetMapping("/overbooking-advice")
    Overbooking.Outcome advice(HttpServletRequest req, @RequestParam int rooms, @RequestParam double showRate, @RequestParam double emptyCost, @RequestParam double walkCost) {
        callers.staff(req);
        check(rooms >= 1 && rooms <= 2000 && showRate > 0 && showRate <= 1 && emptyCost >= 0 && walkCost > 0, "rooms from 1 to 2000, showRate from 0 to 1, positive costs");
        return Overbooking.advise(rooms, showRate, emptyCost, walkCost);
    }

    @GetMapping("/consistency")
    Map<String, Object> consistency(HttpServletRequest req) {
        callers.staff(req);
        var drift = store.drift(clock.instant());
        return Map.of("consistent", drift.isEmpty(), "drift", drift);
    }
}
