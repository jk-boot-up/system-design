package com.jkbootup.hotel.api;

import com.jkbootup.hotel.ApiException;
import com.jkbootup.hotel.booking.BookingService;
import com.jkbootup.hotel.booking.BookingService.HoldCommand;
import com.jkbootup.hotel.core.RatePlan;
import com.jkbootup.hotel.core.Status;
import com.jkbootup.hotel.core.Stay;
import com.jkbootup.hotel.search.SearchService;
import com.jkbootup.hotel.store.Catalogue;
import com.jkbootup.hotel.store.Catalogue.Offer;
import com.jkbootup.hotel.store.Reservations.Reservation;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class GuestController {
    record HoldRequest(Long roomTypeId, LocalDate checkIn, LocalDate checkOut, Integer rooms, Integer guests, RatePlan plan) {}
    record ConfirmRequest(String paymentToken) {}
    record NightView(LocalDate night, int left, long priceCents) {}
    record HotelView(long id, String name, String city, String zone, LocalDate today, List<Catalogue.RoomType> roomTypes) {}

    /** The guest's view; the hotel's counters and other guests never appear in it. */
    record ReservationView(UUID id, String status, long hotelId, long roomTypeId, LocalDate checkIn, LocalDate checkOut, int rooms, int guests, RatePlan plan, String currency, long totalCents, Instant freeCancellationUntil, Instant expiresAt,
                           String paymentReference, long refundCents, String refundState) {
        static ReservationView of(Reservation r) {
            return new ReservationView(r.id(), r.status().name(), r.hotelId(), r.roomTypeId(), r.stay().checkIn(), r.stay().checkOut(), r.rooms(), r.guests(), r.plan(), r.currency(), r.totalCents(), r.cancelBy(),
                    r.status().isHeld() ? r.expiresAt() : null, r.paymentRef(), r.refundCents(), r.refundState());
        }
    }

    private final SearchService search;
    private final BookingService booking;
    private final Catalogue catalogue;
    private final Callers callers;
    private final java.time.Clock clock;

    GuestController(SearchService search, BookingService booking, Catalogue catalogue, Callers callers, java.time.Clock clock) { this.search = search; this.booking = booking; this.catalogue = catalogue; this.callers = callers; this.clock = clock; }

    @GetMapping("/search")
    SearchService.Results search(@RequestParam String city, @RequestParam LocalDate checkIn, @RequestParam LocalDate checkOut, @RequestParam(defaultValue = "2") int guests, @RequestParam(defaultValue = "1") int rooms) {
        if (rooms < 1 || rooms > 5 || guests < rooms || guests > 60) throw new ApiException(400, "INVALID_GUESTS", "rooms from 1 to 5, and at least one guest in each");
        // The hotel's own date is checked per hotel; here only what is in the past everywhere on earth is refused.
        Stay stay = booking.stay(checkIn, checkOut, LocalDate.ofInstant(clock.instant(), java.time.ZoneOffset.UTC).minusDays(2));
        return search.search(city, stay, guests, rooms);
    }

    @GetMapping("/hotels/{id}")
    HotelView hotel(@PathVariable long id) {
        List<Offer> offers = catalogue.ofHotel(id);
        if (offers.isEmpty()) throw new ApiException(404, "HOTEL_NOT_FOUND", "there is no hotel " + id);
        var h = offers.getFirst().hotel();
        return new HotelView(h.id(), h.name(), h.city(), h.zone(), h.time().businessDate(clock.instant()), offers.stream().map(Offer::roomType).toList());
    }

    @GetMapping("/room-types/{id}/nights")
    List<NightView> nights(@PathVariable long id, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        if (!to.isAfter(from) || from.plusDays(62).isBefore(to)) throw new ApiException(400, "INVALID_STAY", "from one to 62 nights");
        return catalogue.nights(catalogue.offer(id).roomType().id(), from, to).stream().map(n -> new NightView(n.night(), n.left(), n.priceCents())).toList();
    }

    @PostMapping("/reservations")
    ResponseEntity<ReservationView> hold(HttpServletRequest req, @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody HoldRequest r) {
        String guest = callers.any(req).name();
        if (r.roomTypeId() == null) throw new ApiException(400, "INVALID_REQUEST", "roomTypeId is required");
        int rooms = r.rooms() == null ? 1 : r.rooms();
        var h = booking.hold(guest, key, new HoldCommand(r.roomTypeId(), r.checkIn(), r.checkOut(), rooms, r.guests() == null ? rooms : r.guests(), r.plan() == null ? RatePlan.FLEX : r.plan()));
        ReservationView view = ReservationView.of(h.reservation());
        return h.repeated() ? ResponseEntity.ok().header("Idempotent-Replay", "true").body(view) : ResponseEntity.created(URI.create("/api/v1/reservations/" + view.id())).body(view);
    }

    @GetMapping("/reservations")
    List<ReservationView> all(HttpServletRequest req) { return booking.all(callers.any(req).name()).stream().map(ReservationView::of).toList(); }

    @GetMapping("/reservations/{id}")
    ReservationView one(HttpServletRequest req, @PathVariable UUID id) { return ReservationView.of(booking.get(callers.any(req).name(), id)); }

    /** 200 when paid, 202 when the provider has not answered: the guest then asks again with GET instead of paying again. */
    @PostMapping("/reservations/{id}/confirm")
    ResponseEntity<ReservationView> confirm(HttpServletRequest req, @PathVariable UUID id, @RequestBody ConfirmRequest r) {
        Reservation x = booking.confirm(callers.any(req).name(), id, r.paymentToken());
        return x.status() == Status.PAYING ? ResponseEntity.accepted().header("Retry-After", "5").body(ReservationView.of(x)) : ResponseEntity.ok(ReservationView.of(x));
    }

    @PostMapping("/reservations/{id}/cancel")
    ReservationView cancel(HttpServletRequest req, @PathVariable UUID id) { return ReservationView.of(booking.cancel(callers.any(req).name(), id)); }
}
