package com.jkbootup.booking.service;

import com.jkbootup.booking.BookingProperties;
import com.jkbootup.booking.core.PaymentGateway;
import com.jkbootup.booking.core.SeatLabels;
import com.jkbootup.booking.store.BookingStore;
import com.jkbootup.booking.store.BookingStore.Booking;
import com.jkbootup.booking.store.BookingStore.Event;
import com.jkbootup.booking.store.BookingStore.Hold;
import com.jkbootup.booking.store.BookingStore.Seat;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class BookingService {
    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    public static final class ApiException extends RuntimeException {
        public final int status;
        public final String code;
        public final Map<String, Object> extra;

        public ApiException(int status, String code, String message) { this(status, code, message, Map.of()); }

        public ApiException(int status, String code, String message, Map<String, Object> extra) {
            super(message);
            this.status = status;
            this.code = code;
            this.extra = extra;
        }
    }

    private record Cached(Instant at, List<Seat> seats) {}

    private final BookingStore store;
    private final WaitingRoom room;
    private final PaymentGateway payments;
    private final BookingProperties props;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final Map<String, Cached> seatMaps = new ConcurrentHashMap<>();

    public BookingService(BookingStore store, WaitingRoom room, PaymentGateway payments, BookingProperties props, Clock clock, TransactionTemplate tx) {
        this.store = store;
        this.room = room;
        this.payments = payments;
        this.props = props;
        this.clock = clock;
        this.tx = tx;
    }

    // ---- events
    public Event createEvent(String admin, String name, int rows, int seatsPerRow, long priceCents, boolean waitingRoom, int admitPerSecond, Integer holdSeconds) {
        if (!props.adminUsers().contains(admin)) throw new ApiException(403, "NOT_ADMIN", "only an administrator may create events");
        if (name == null || name.isBlank() || name.length() > 200) throw new ApiException(400, "INVALID_NAME", "name must be 1-200 characters");
        if (rows < 1 || rows > 200 || seatsPerRow < 1 || seatsPerRow > 500 || (long) rows * seatsPerRow > props.maxSeatsPerEvent()) throw new ApiException(400, "INVALID_LAYOUT", "rows 1-200, seatsPerRow 1-500, at most " + props.maxSeatsPerEvent() + " seats");
        if (priceCents < 0 || priceCents > 100_000_000) throw new ApiException(400, "INVALID_PRICE", "priceCents must be 0-100000000");
        if (admitPerSecond < 1 || admitPerSecond > 100_000) throw new ApiException(400, "INVALID_RATE", "admitPerSecond must be 1-100000");
        int hold = holdSeconds == null ? (int) props.holdTtl().toSeconds() : holdSeconds;
        if (hold < 5 || hold > 1800) throw new ApiException(400, "INVALID_HOLD_SECONDS", "holdSeconds must be 5-1800");
        List<String> labels = new ArrayList<>();
        for (int r = 0; r < rows; r++) for (int n = 1; n <= seatsPerRow; n++) labels.add(SeatLabels.seat(r, n));
        String id = UUID.randomUUID().toString();
        tx.executeWithoutResult(s -> store.createEvent(id, name.strip(), hold, waitingRoom, admitPerSecond, admin, labels, priceCents, clock.instant()));
        return store.event(id).orElseThrow();
    }

    public Event event(String id) { return store.event(uuid(id)).orElseThrow(() -> new ApiException(404, "EVENT_NOT_FOUND", "no such event")); }

    public BookingStore.Counts counts(String id) { return store.counts(event(id).id(), clock.instant()); }

    /** The seat map, at most {@code seatMapCache} old: a flash sale reloads it constantly and the answer only has to be roughly current (a stale 'available' just loses the race at hold time). */
    public List<Seat> seatMap(String id) {
        Event e = event(id);
        Instant now = clock.instant();
        Cached c = seatMaps.get(e.id());
        if (c != null && Duration.between(c.at(), now).compareTo(props.seatMapCache()) < 0) return c.seats();
        List<Seat> fresh = store.seatMap(e.id(), now);
        seatMaps.put(e.id(), new Cached(now, fresh));
        return fresh;
    }

    // ---- waiting room
    public WaitingRoom.Status joinQueue(String eventId, String user) {
        Event e = event(eventId);
        if (!e.waitingRoom()) throw new ApiException(409, "NO_WAITING_ROOM", "this event has no waiting room");
        return room.join(e.id(), user);
    }

    public WaitingRoom.Status queueStatus(String eventId, String user) {
        Event e = event(eventId);
        if (!e.waitingRoom()) throw new ApiException(409, "NO_WAITING_ROOM", "this event has no waiting room");
        return room.status(e.id(), user);
    }

    // ---- hold
    public Hold hold(String user, String eventId, List<String> requested) {
        Event e = event(eventId);
        if (requested == null || requested.isEmpty()) throw new ApiException(400, "NO_SEATS", "choose at least one seat");
        if (requested.size() > props.maxSeatsPerHold()) throw new ApiException(400, "TOO_MANY_SEATS", "at most " + props.maxSeatsPerHold() + " seats per hold");
        if (new HashSet<>(requested).size() != requested.size()) throw new ApiException(400, "DUPLICATE_SEATS", "a seat was named twice");
        for (String s : requested) if (!SeatLabels.valid(s)) throw new ApiException(400, "INVALID_SEAT", "invalid seat name: " + s);
        if (e.waitingRoom() && !room.hasPass(e.id(), user)) throw new ApiException(403, "NOT_ADMITTED", "join the waiting room and wait to be admitted");
        List<String> ids = requested.stream().sorted().toList();
        Instant now = clock.instant();
        Instant expires = now.plusSeconds(e.holdSeconds());
        String holdId = UUID.randomUUID().toString();
        return tx.execute(s -> {
            store.liveHoldForUpdate(e.id(), user).ifPresent(old -> {
                if (old.expiresAt().isAfter(now)) throw new ApiException(409, "ALREADY_HAS_HOLD", "release or complete your current hold first", Map.of("holdId", old.id()));
                store.setHoldStatus(old.id(), "EXPIRED");           // stale: free it so the buyer can try again
                store.freeSeats(old.id());
            });
            List<Seat> rows = store.lockSeats(e.id(), ids);
            if (rows.size() != ids.size()) {
                List<String> known = rows.stream().map(Seat::seatId).toList();
                throw new ApiException(404, "UNKNOWN_SEAT", "no such seat: " + ids.stream().filter(i -> !known.contains(i)).toList());
            }
            List<String> taken = rows.stream().filter(r -> !(r.status().equals("AVAILABLE") || (r.status().equals("HELD") && !r.holdExpiresAt().isAfter(now)))).map(Seat::seatId).toList();
            if (!taken.isEmpty()) throw new ApiException(409, "SEATS_UNAVAILABLE", "seats already taken: " + taken, Map.of("unavailable", taken));
            long total = rows.stream().mapToLong(Seat::priceCents).sum();
            store.markHeld(e.id(), ids, holdId, expires);
            if (!store.insertHold(holdId, e.id(), user, ids, total, expires, now)) throw new ApiException(409, "ALREADY_HAS_HOLD", "release or complete your current hold first");
            return store.hold(holdId).orElseThrow();
        });
    }

    public Hold getHold(String user, String id) { return ownedHold(user, id); }

    public void release(String user, String id) {
        ownedHold(user, id);
        tx.executeWithoutResult(s -> {
            Hold h = store.holdForUpdate(id).orElseThrow();
            if (h.status().equals("PAYING")) throw new ApiException(409, "PAYMENT_IN_PROGRESS", "the payment for this hold is in progress");
            if (!h.status().equals("ACTIVE")) throw new ApiException(409, "HOLD_NOT_ACTIVE", "this hold is " + h.status().toLowerCase());
            store.setHoldStatus(id, "RELEASED");
            store.freeSeats(id);
        });
    }

    // ---- confirm
    public record Confirmation(Booking booking, boolean repeated) {}

    /** Pays for a hold. Safe to call again with the same hold: the second call returns the first booking. */
    public Confirmation confirm(String user, String holdId, String paymentToken) {
        Hold h0 = ownedHold(user, holdId);
        if (h0.status().equals("CONFIRMED")) return new Confirmation(store.bookingForHold(holdId).orElseThrow(), true);
        Instant now = clock.instant();
        // 1. protect the seats for the duration of the payment, so a slow payment cannot lose them
        Hold h = tx.execute(s -> store.beginPayment(holdId, user, now, now.plus(props.payWindow()))).orElseThrow(() -> {
            Hold cur = store.hold(holdId).orElse(h0);
            if (cur.status().equals("PAYING") && cur.expiresAt().isAfter(now)) return new ApiException(409, "PAYMENT_IN_PROGRESS", "a payment for this hold is already in progress");
            return new ApiException(410, "HOLD_EXPIRED", "this hold has expired or was released; choose seats again");
        });
        // 2. charge, outside any transaction and keyed by the hold so a retry never charges twice
        PaymentGateway.Result paid = payments.charge(holdId + ":" + paymentToken, h.totalCents(), paymentToken);
        if (!paid.approved()) {
            tx.executeWithoutResult(s -> { if (store.holdForUpdate(holdId).orElseThrow().status().equals("PAYING")) store.setHoldStatus(holdId, "ACTIVE"); });
            throw new ApiException(402, "PAYMENT_DECLINED", String.valueOf(paid.reason()));
        }
        // 3. sell the seats and write the booking, atomically
        try {
            return tx.execute(s -> {
                Hold locked = store.holdForUpdate(holdId).orElseThrow();
                if (locked.status().equals("CONFIRMED")) return new Confirmation(store.bookingForHold(holdId).orElseThrow(), true);
                if (!locked.status().equals("PAYING")) throw new ApiException(410, "HOLD_EXPIRED", "the hold expired while the payment was processed; the payment is refunded");
                String bookingId = UUID.randomUUID().toString();
                int sold = store.sellSeats(holdId, bookingId);
                if (sold != locked.seats().size()) throw new ApiException(410, "HOLD_EXPIRED", "the seats are no longer held; the payment is refunded");
                store.insertBooking(bookingId, locked, paid.reference(), clock.instant());
                store.setHoldStatus(holdId, "CONFIRMED");
                return new Confirmation(store.booking(bookingId).orElseThrow(), false);
            });
        } catch (ApiException e) {
            if (e.status == 410) payments.refund(paid.reference());
            throw e;
        }
    }

    public Booking booking(String user, String id) {
        Booking b = store.booking(uuid(id)).orElseThrow(() -> new ApiException(404, "BOOKING_NOT_FOUND", "no such booking"));
        if (!b.userId().equals(user)) throw new ApiException(403, "NOT_YOUR_BOOKING", "this booking belongs to someone else");
        return b;
    }

    public List<Booking> bookings(String user) { return store.bookingsOf(user); }

    // ---- housekeeping
    @Scheduled(fixedDelayString = "${booking.sweep-interval:5s}")
    void sweepTick() {
        if (props.sweeperEnabled()) sweep();
    }

    /** Frees seats of holds that ran out. Not needed for correctness (a held seat past its time is treated as free) but keeps the counts and the table honest. */
    public int sweep() {
        try {
            int total = 0, n;
            do { n = tx.execute(s -> store.sweep(clock.instant(), 500)); total += n; } while (n == 500);
            if (total > 0) log.info("expired {} holds", total);
            return total;
        } catch (RuntimeException e) {
            log.warn("sweep: {}", e.toString());
            return 0;
        }
    }

    private Hold ownedHold(String user, String id) {
        Hold h = store.hold(uuid(id)).orElseThrow(() -> new ApiException(404, "HOLD_NOT_FOUND", "no such hold"));
        if (!h.userId().equals(user)) throw new ApiException(403, "NOT_YOUR_HOLD", "this hold belongs to someone else");
        return h;
    }

    private static String uuid(String id) {
        try { return UUID.fromString(id).toString(); } catch (IllegalArgumentException e) { throw new ApiException(404, "NOT_FOUND", "not found"); }
    }
}
