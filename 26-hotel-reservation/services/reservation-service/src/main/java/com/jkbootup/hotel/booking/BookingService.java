package com.jkbootup.hotel.booking;

import com.jkbootup.hotel.ApiException;
import com.jkbootup.hotel.HotelProperties;
import com.jkbootup.hotel.core.Pricing;
import com.jkbootup.hotel.core.RatePlan;
import com.jkbootup.hotel.core.Status;
import com.jkbootup.hotel.core.Stay;
import com.jkbootup.hotel.events.Outbox;
import com.jkbootup.hotel.inventory.NightCounters;
import com.jkbootup.hotel.inventory.NightCounters.Moved;
import com.jkbootup.hotel.inventory.NightCounters.SoldOut;
import com.jkbootup.hotel.payments.Payments;
import com.jkbootup.hotel.search.AvailabilityCache;
import com.jkbootup.hotel.store.Catalogue;
import com.jkbootup.hotel.store.Catalogue.Night;
import com.jkbootup.hotel.store.Catalogue.Offer;
import com.jkbootup.hotel.store.Reservations;
import com.jkbootup.hotel.store.Reservations.Reservation;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Hold, pay, cancel. Two habits keep it both safe and quick:
 * the nights, which everybody wants, are the last rows a transaction touches, so they are locked for one round trip and the commit;
 * and no transaction is open while the payment provider is asked.
 */
@Service
public class BookingService {
    public record HoldCommand(long roomTypeId, LocalDate checkIn, LocalDate checkOut, int rooms, int guests, RatePlan plan) {}

    /** @param repeated the same key was seen before; nothing new was taken */
    public record Held(Reservation reservation, boolean repeated) {}

    private static final int TRIES = 8;

    private final TransactionTemplate tx;
    private final Catalogue catalogue;
    private final Reservations store;
    private final NightCounters counters;
    private final Payments payments;
    private final AvailabilityCache cache;
    private final Outbox outbox;
    private final HotelProperties props;
    private final Clock clock;
    private final MeterRegistry metrics;

    BookingService(TransactionTemplate tx, Catalogue catalogue, Reservations store, NightCounters counters, Payments payments, AvailabilityCache cache, Outbox outbox, HotelProperties props, Clock clock, MeterRegistry metrics) {
        this.tx = tx;
        this.catalogue = catalogue;
        this.store = store;
        this.counters = counters;
        this.payments = payments;
        this.cache = cache;
        this.outbox = outbox;
        this.props = props;
        this.clock = clock;
        this.metrics = metrics;
    }

    // ---- hold

    public Held hold(String guest, String key, HoldCommand c) {
        Timer.Sample time = Timer.start(metrics);
        String result = "error";
        try {
            Held h = holdOrRefuse(guest, key, c);
            result = h.repeated ? "repeated" : "held";
            return h;
        } catch (ApiException e) { result = e.code.toLowerCase(); throw e; }
        finally { time.stop(metrics.timer("hotel.hold", "result", result)); }
    }

    private Held holdOrRefuse(String guest, String key, HoldCommand c) {
        if (key == null || !key.matches("[A-Za-z0-9_-]{8,80}")) throw new ApiException(400, "IDEMPOTENCY_KEY_REQUIRED", "send an Idempotency-Key header of 8 to 80 letters, digits, '-' or '_'");
        Offer offer = catalogue.offer(c.roomTypeId);
        Stay stay = checked(c, offer);
        String hash = hash(c);
        boolean swept = false;
        for (int attempt = 1; ; attempt++) {
            try {
                Held h = tx.execute(s -> holdOnce(guest, key, hash, c, stay, offer));
                if (!h.repeated) cache.forget(c.roomTypeId, stay.nights());
                return h;
            } catch (Moved e) {
                metrics.counter("hotel.version.conflicts").increment();
                if (attempt >= TRIES) throw new ApiException(503, "BUSY", "many guests want these nights right now; send the same request again");
                pause(attempt);
            } catch (SoldOut e) {
                // Rooms may still be taken by holds that ended but were not swept yet. A guest must not depend on the sweeper's timetable.
                if (!swept && expire(store.overdueHolds(c.roomTypeId, stay, clock.instant())) > 0) { swept = true; continue; }
                throw soldOut(c, stay);
            }
        }
    }

    private Held holdOnce(String guest, String key, String hash, HoldCommand c, Stay stay, Offer offer) {
        Instant now = clock.instant();
        store.lockGuest(guest);
        var known = store.key(guest, key);
        if (known.isPresent()) {
            if (!known.get().hash().equals(hash)) throw new ApiException(422, "IDEMPOTENCY_KEY_REUSED", "this Idempotency-Key was used for a different request");
            return new Held(store.find(known.get().reservation()).orElseThrow(), true);
        }
        if (store.liveHolds(guest, now) >= props.maxLiveHolds()) throw new ApiException(409, "TOO_MANY_HOLDS", "pay for or release one of your " + props.maxLiveHolds() + " open holds");
        List<Night> nights = catalogue.nights(c.roomTypeId, stay.checkIn(), stay.checkOut());
        if (nights.size() != stay.length()) throw new ApiException(404, "NOT_ON_SALE", "some of these nights are not on sale yet");
        Pricing.Quote quote = Pricing.quote(nights.stream().map(Night::priceCents).toList(), c.plan, c.rooms);
        Instant cancelBy = c.plan.freeCancelDays == null ? null : offer.hotel().time().cancelBy(stay, c.plan.freeCancelDays);
        Reservation r = new Reservation(UUID.randomUUID(), offer.hotel().id(), c.roomTypeId, guest, stay, c.rooms, c.guests, c.plan, Status.HELD, offer.hotel().currency(), quote.totalCents(), quote.firstNightCents(),
                cancelBy, now.plus(props.holdTtl()), 0, null, null, 0, "NONE", now);
        store.insert(r);
        store.rememberKey(guest, key, hash, r.id(), now);
        counters.take(props.strategy(), c.roomTypeId, stay.nights(), c.rooms);       // last: from here on others wait for our commit
        return new Held(r, false);
    }

    private Stay checked(HoldCommand c, Offer offer) {
        if (c.rooms < 1 || c.rooms > props.maxRooms()) throw new ApiException(400, "INVALID_ROOMS", "rooms must be between 1 and " + props.maxRooms());
        if (c.guests < c.rooms || c.guests > c.rooms * offer.roomType().sleeps()) throw new ApiException(400, "INVALID_GUESTS", "this room sleeps " + offer.roomType().sleeps() + "; every room needs a guest");
        return stay(c.checkIn, c.checkOut, offer.hotel().time().businessDate(clock.instant()));
    }

    /** @param today the hotel's date: at noon in Honolulu it is already tomorrow in Tokyo */
    public Stay stay(LocalDate in, LocalDate out, LocalDate today) {
        if (in == null || out == null || !out.isAfter(in)) throw new ApiException(400, "INVALID_STAY", "checkOut must be after checkIn");
        if (in.isBefore(today)) throw new ApiException(400, "STAY_IN_THE_PAST", "at the hotel it is already " + today);
        if (in.plusDays(props.maxNights()).isBefore(out)) throw new ApiException(400, "STAY_TOO_LONG", "at most " + props.maxNights() + " nights");
        return new Stay(in, out);
    }

    private ApiException soldOut(HoldCommand c, Stay stay) {
        List<Night> nights = catalogue.nights(c.roomTypeId, stay.checkIn(), stay.checkOut());
        cache.forget(c.roomTypeId, stay.nights());      // the guest came from a search that promised a room; the next search should not
        return new ApiException(409, "SOLD_OUT", "not enough rooms on every night of this stay", Map.of("fullNights", nights.stream().filter(n -> n.left() < c.rooms).map(n -> n.night().toString()).toList()));
    }

    // ---- pay

    /** @param paying this call moved the hold to PAYING, so this call, and no other, asks for the money */
    private record Start(Reservation before, boolean paying) {}

    public Reservation confirm(String guest, UUID id, String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{1,80}")) throw new ApiException(400, "INVALID_PAYMENT_TOKEN", "paymentToken is required");
        Start start = tx.execute(s -> {
            Reservation x = mine(store.lock(id).orElse(null), guest);
            Instant now = clock.instant();
            boolean mayPay = x.status() == Status.HELD && x.expiresAt().isAfter(now);
            if (mayPay) store.startPaying(x, id + ":" + (x.attempt() + 1), now.plus(props.payWindow()), now);
            return new Start(x, mayPay);
        });
        Reservation r = start.before;
        if (!start.paying) switch (r.status()) {
            case CONFIRMED, CHECKED_IN, CHECKED_OUT, PAYING -> { return r; }      // the guest pressed the button twice
            case HELD, EXPIRED -> { expire(List.of(id)); throw holdExpired(); }
            default -> throw new ApiException(409, "NOT_PAYABLE", "the reservation is " + r.status());
        }
        String key = id + ":" + (r.attempt() + 1);
        Payments.Result result = payments.charge(key, r.totalCents(), r.currency(), token);       // no transaction, no connection held
        Reservation after = settle(id, key, result);
        if (after.status() == Status.HELD) throw new ApiException(402, "PAYMENT_DECLINED", "the card was declined; the rooms are kept for you until " + after.expiresAt(), Map.of("expiresAt", after.expiresAt().toString()));
        return after;
    }

    private static ApiException holdExpired() { return new ApiException(410, "HOLD_EXPIRED", "the time to pay is over; please search again"); }

    /**
     * Writes down what the provider said. The answer to the guest's request and the reconciler can both arrive here, in any order and more than
     * once: the row lock and the payment key make sure that only the first one for this attempt changes anything.
     */
    private Reservation settle(UUID id, String key, Payments.Result result) {
        metrics.counter("hotel.payments", "outcome", result.outcome().name().toLowerCase()).increment();
        tx.executeWithoutResult(s -> {
            Reservation r = store.lock(id).orElseThrow();
            Instant now = clock.instant();
            if (r.status() != Status.PAYING || !key.equals(r.paymentKey())) return;
            switch (result.outcome()) {
                case APPROVED -> {
                    store.paid(r, result.reference(), now);
                    outbox.add("ReservationConfirmed", r, now);
                    counters.move(r.roomTypeId(), r.stay().nights(), -r.rooms(), r.rooms());
                }
                case DECLINED, VOIDED -> {
                    Instant atLeast = now.plus(props.retryWindow()), original = r.createdAt().plus(props.holdTtl());
                    store.move(r, Status.HELD, original.isAfter(atLeast) ? original : atLeast, now);
                }
                case UNKNOWN -> { }      // stays PAYING, with its rooms, until the reconciler gets an answer
            }
        });
        return store.find(id).orElseThrow();
    }

    /** Payments without an answer. Settling closes the key first, so the outcome can no longer change behind our back. */
    public int reconcile(int max) {
        int done = 0;
        for (UUID id : store.overdue(Status.PAYING, clock.instant(), max)) {
            String key = store.find(id).orElseThrow().paymentKey();
            Payments.Result result = payments.settle(key);
            if (result.outcome() == Payments.Outcome.UNKNOWN) break;      // the provider is down: no reason to ask for the others now
            settle(id, key, result);
            done++;
        }
        return done;
    }

    // ---- end

    public Reservation cancel(String guest, UUID id) {
        Reservation before = tx.execute(s -> {
            Reservation r = mine(store.lock(id).orElse(null), guest);
            Instant now = clock.instant();
            switch (r.status()) {
                case HELD -> {
                    store.move(r, Status.RELEASED, r.expiresAt(), now);
                    counters.move(r.roomTypeId(), r.stay().nights(), -r.rooms(), 0);
                }
                case CONFIRMED -> {
                    if (catalogue.offer(r.roomTypeId()).hotel().time().businessDate(now).isAfter(r.stay().checkIn())) throw new ApiException(409, "TOO_LATE", "the arrival day is over");
                    boolean inTime = r.cancelBy() != null && !now.isAfter(r.cancelBy());
                    store.move(r, Status.CANCELLED, r.expiresAt(), now);
                    store.oweRefund(id, r.plan().refund(r.totalCents(), r.firstNightCents(), inTime));      // paid out by a job, so a slow provider cannot stop a cancellation
                    outbox.add("ReservationCancelled", r, now);
                    counters.move(r.roomTypeId(), r.stay().nights(), 0, -r.rooms());
                }
                case CANCELLED, RELEASED -> { }
                case PAYING -> throw new ApiException(409, "PAYMENT_RUNNING", "the payment is not answered yet; try again in a moment");
                default -> throw new ApiException(409, "NOT_CANCELLABLE", "the reservation is " + r.status());
            }
            return r;
        });
        if (!before.status().isFinal()) cache.forget(before.roomTypeId(), before.stay().nights());
        return store.find(id).orElseThrow();
    }

    public int payRefunds(int max) {
        int done = 0;
        for (Reservation r : store.refundsOwed(max)) {
            if (!payments.refund(r.paymentKey(), r.refundCents())) break;
            store.refunded(r.id());
            done++;
        }
        return done;
    }

    public int expireOverdue(int max) { return expire(store.overdue(Status.HELD, clock.instant(), max)); }

    /** One transaction per hold: each looks again under the row lock, because the guest may have pressed "pay" in the meantime. */
    private int expire(List<UUID> ids) {
        int n = 0;
        for (UUID id : ids) {
            Reservation gone = tx.execute(s -> {
                Reservation r = store.lock(id).orElseThrow();
                Instant now = clock.instant();
                if (r.status() != Status.HELD || r.expiresAt().isAfter(now)) return null;
                store.move(r, Status.EXPIRED, r.expiresAt(), now);
                counters.move(r.roomTypeId(), r.stay().nights(), -r.rooms(), 0);
                return r;
            });
            if (gone != null) { n++; cache.forget(gone.roomTypeId(), gone.stay().nights()); }
        }
        if (n > 0) metrics.counter("hotel.holds.expired").increment(n);
        return n;
    }

    public Reservation get(String guest, UUID id) { return mine(store.find(id).orElse(null), guest); }

    public List<Reservation> all(String guest) { return store.ofGuest(guest); }

    /** Somebody else's reservation looks exactly like one that does not exist. */
    private static Reservation mine(Reservation r, String guest) {
        if (r == null || !r.guest().equals(guest)) throw new ApiException(404, "RESERVATION_NOT_FOUND", "you have no such reservation");
        return r;
    }

    private static String hash(HoldCommand c) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(c.toString().getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** Random waiting, longer each time: guests who collided once should not come back at the same moment. */
    private static void pause(int attempt) {
        try { Thread.sleep(Duration.ofMillis(ThreadLocalRandom.current().nextLong(1, 5L << attempt))); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
