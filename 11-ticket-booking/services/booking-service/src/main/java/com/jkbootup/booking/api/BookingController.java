package com.jkbootup.booking.api;

import com.jkbootup.booking.BookingProperties;
import com.jkbootup.booking.core.TokenService;
import com.jkbootup.booking.service.BookingService;
import com.jkbootup.booking.service.BookingService.ApiException;
import com.jkbootup.booking.service.WaitingRoom;
import com.jkbootup.booking.store.BookingStore.Booking;
import com.jkbootup.booking.store.BookingStore.Event;
import com.jkbootup.booking.store.BookingStore.Hold;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class BookingController {
    record TokenRequest(String userId) {}
    record CreateEvent(String name, Integer rows, Integer seatsPerRow, Long priceCents, Boolean waitingRoom, Integer admitPerSecond, Integer holdSeconds) {}
    record HoldRequest(List<String> seats) {}
    record ConfirmRequest(String paymentToken) {}
    record EventView(String id, String name, int holdSeconds, boolean waitingRoom, int admitPerSecond, long available, long held, long sold) {}
    record SeatView(String seatId, String status, long priceCents) {}
    record QueueView(long ticket, long position, boolean admitted) {}
    record HoldView(String id, String eventId, String status, List<String> seats, long totalCents, Instant expiresAt, long secondsLeft) {}
    record BookingView(String id, String holdId, String eventId, List<String> seats, long totalCents, String paymentRef, Instant createdAt) {}

    private final TokenService tokens;
    private final BookingService service;
    private final BookingProperties props;
    private final java.time.Clock clock;

    BookingController(TokenService tokens, BookingService service, BookingProperties props, java.time.Clock clock) {
        this.tokens = tokens;
        this.service = service;
        this.props = props;
        this.clock = clock;
    }

    private String user(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        return tokens.verify(h != null && h.startsWith("Bearer ") ? h.substring(7).strip() : null).orElseThrow(() -> new ApiException(401, "UNAUTHENTICATED", "a valid bearer token is required"));
    }

    private EventView view(Event e) {
        var c = service.counts(e.id());
        return new EventView(e.id(), e.name(), e.holdSeconds(), e.waitingRoom(), e.admitPerSecond(), c.available(), c.held(), c.sold());
    }

    private HoldView view(Hold h) {
        return new HoldView(h.id(), h.eventId(), h.status(), h.seats(), h.totalCents(), h.expiresAt(), Math.max(0, h.expiresAt().getEpochSecond() - clock.instant().getEpochSecond()));
    }

    private static BookingView view(Booking b) { return new BookingView(b.id(), b.holdId(), b.eventId(), b.seats(), b.totalCents(), b.paymentRef(), b.createdAt()); }

    @PostMapping("/dev/token")
    Map<String, String> devToken(@RequestBody TokenRequest r) {
        if (!props.devTokens()) throw new ApiException(404, "NOT_FOUND", "not found");
        if (r.userId() == null || !TokenService.USER.matcher(r.userId()).matches()) throw new ApiException(400, "INVALID_USER", "userId is 1-64 characters of A-Z a-z 0-9 . _ @ -");
        return Map.of("token", tokens.issue(r.userId()));
    }

    @PostMapping("/events")
    ResponseEntity<EventView> createEvent(HttpServletRequest req, @RequestBody CreateEvent r) {
        if (r.rows() == null || r.seatsPerRow() == null || r.priceCents() == null) throw new ApiException(400, "INVALID_LAYOUT", "rows, seatsPerRow and priceCents are required");
        Event e = service.createEvent(user(req), r.name(), r.rows(), r.seatsPerRow(), r.priceCents(), Boolean.TRUE.equals(r.waitingRoom()), r.admitPerSecond() == null ? 50 : r.admitPerSecond(), r.holdSeconds());
        return ResponseEntity.created(URI.create("/api/v1/events/" + e.id())).body(view(e));
    }

    @GetMapping("/events/{id}")
    EventView event(@PathVariable String id) { return view(service.event(id)); }

    @GetMapping("/events/{id}/seats")
    List<SeatView> seats(@PathVariable String id) { return service.seatMap(id).stream().map(s -> new SeatView(s.seatId(), s.status(), s.priceCents())).toList(); }

    @PostMapping("/events/{id}/waiting-room")
    QueueView join(HttpServletRequest req, @PathVariable String id) { return queue(service.joinQueue(id, user(req))); }

    @GetMapping("/events/{id}/waiting-room")
    QueueView queueStatus(HttpServletRequest req, @PathVariable String id) { return queue(service.queueStatus(id, user(req))); }

    private static QueueView queue(WaitingRoom.Status s) { return new QueueView(s.ticket(), s.position(), s.admitted()); }

    @PostMapping("/events/{id}/holds")
    ResponseEntity<HoldView> hold(HttpServletRequest req, @PathVariable String id, @RequestBody HoldRequest r) {
        Hold h = service.hold(user(req), id, r.seats());
        return ResponseEntity.created(URI.create("/api/v1/holds/" + h.id())).body(view(h));
    }

    @GetMapping("/holds/{id}")
    HoldView hold(HttpServletRequest req, @PathVariable String id) { return view(service.getHold(user(req), id)); }

    @DeleteMapping("/holds/{id}")
    ResponseEntity<Void> release(HttpServletRequest req, @PathVariable String id) {
        service.release(user(req), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/holds/{id}/confirm")
    ResponseEntity<BookingView> confirm(HttpServletRequest req, @PathVariable String id, @RequestBody ConfirmRequest r) {
        var c = service.confirm(user(req), id, r.paymentToken());
        return c.repeated() ? ResponseEntity.ok(view(c.booking())) : ResponseEntity.created(URI.create("/api/v1/bookings/" + c.booking().id())).body(view(c.booking()));
    }

    @GetMapping("/bookings")
    List<BookingView> bookings(HttpServletRequest req) { return service.bookings(user(req)).stream().map(BookingController::view).toList(); }

    @GetMapping("/bookings/{id}")
    BookingView booking(HttpServletRequest req, @PathVariable String id) { return view(service.booking(user(req), id)); }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(e.status), e.getMessage());
        p.setTitle(e.code);
        p.setProperty("code", e.code);
        e.extra.forEach(p::setProperty);
        return ResponseEntity.status(e.status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(p);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(Exception e) { return api(new ApiException(400, "INVALID_REQUEST", "the request body is missing or not valid JSON for this endpoint")); }
}
