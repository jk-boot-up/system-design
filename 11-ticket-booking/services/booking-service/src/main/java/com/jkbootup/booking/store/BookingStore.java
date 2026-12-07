package com.jkbootup.booking.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL. The seat row is the lock: ownership changes only by conditional updates of that row, always in seat-id order. */
@Repository
public class BookingStore {
    public record Event(String id, String name, int holdSeconds, boolean waitingRoom, int admitPerSecond, Instant createdAt) {}
    public record Seat(String seatId, long priceCents, String status, String holdId, Instant holdExpiresAt) {}
    public record Hold(String id, String eventId, String userId, String status, List<String> seats, long totalCents, Instant expiresAt, Instant createdAt) {}
    public record Booking(String id, String holdId, String eventId, String userId, List<String> seats, long totalCents, String paymentRef, Instant createdAt) {}
    public record Counts(long available, long held, long sold) {}

    private final JdbcClient db;

    public BookingStore(JdbcClient db) { this.db = db; }

    private static Instant ts(ResultSet rs, String c) throws SQLException {
        Timestamp t = rs.getTimestamp(c);
        return t == null ? null : t.toInstant();
    }

    private static List<String> arr(ResultSet rs, String c) throws SQLException {
        return Arrays.asList((String[]) rs.getArray(c).getArray());
    }

    private static Hold hold(ResultSet rs) throws SQLException {
        return new Hold(rs.getString("id"), rs.getString("event_id"), rs.getString("user_id"), rs.getString("status"), arr(rs, "seats"), rs.getLong("total_cents"), ts(rs, "expires_at"), ts(rs, "created_at"));
    }

    private static Booking booking(ResultSet rs) throws SQLException {
        return new Booking(rs.getString("id"), rs.getString("hold_id"), rs.getString("event_id"), rs.getString("user_id"), arr(rs, "seats"), rs.getLong("total_cents"), rs.getString("payment_ref"), ts(rs, "created_at"));
    }

    // ---- events and seats
    public void createEvent(String id, String name, int holdSeconds, boolean waitingRoom, int admitPerSecond, String by, List<String> labels, long priceCents, Instant now) {
        db.sql("INSERT INTO events (id, name, hold_seconds, waiting_room, admit_per_second, created_by, created_at) VALUES (:id::uuid, :n, :h, :w, :a, :by, :now)")
                .param("id", id).param("n", name).param("h", holdSeconds).param("w", waitingRoom).param("a", admitPerSecond).param("by", by).param("now", Timestamp.from(now)).update();
        db.sql("INSERT INTO seats (event_id, seat_id, price_cents, status) SELECT :id::uuid, s, :p, 'AVAILABLE' FROM unnest(:labels::text[]) AS s")
                .param("id", id).param("p", priceCents).param("labels", labels.toArray(String[]::new)).update();
    }

    public Optional<Event> event(String id) {
        return db.sql("SELECT * FROM events WHERE id = :id::uuid").param("id", id)
                .query((rs, i) -> new Event(rs.getString("id"), rs.getString("name"), rs.getInt("hold_seconds"), rs.getBoolean("waiting_room"), rs.getInt("admit_per_second"), ts(rs, "created_at"))).optional();
    }

    public List<Event> waitingRoomEvents() {
        return db.sql("SELECT * FROM events WHERE waiting_room").query((rs, i) -> new Event(rs.getString("id"), rs.getString("name"), rs.getInt("hold_seconds"), true, rs.getInt("admit_per_second"), ts(rs, "created_at"))).list();
    }

    /** Seat map; a hold whose time has run out already counts as available even before the sweeper has cleaned it. */
    public List<Seat> seatMap(String eventId, Instant now) {
        return db.sql("SELECT seat_id, price_cents, CASE WHEN status = 'HELD' AND hold_expires_at <= :now THEN 'AVAILABLE' ELSE status END AS st, hold_id, hold_expires_at FROM seats WHERE event_id = :e::uuid ORDER BY length(seat_id), seat_id")
                .param("e", eventId).param("now", Timestamp.from(now)).query((rs, i) -> new Seat(rs.getString("seat_id"), rs.getLong("price_cents"), rs.getString("st"), null, null)).list();
    }

    public Counts counts(String eventId, Instant now) {
        return db.sql("SELECT count(*) FILTER (WHERE status = 'AVAILABLE' OR (status = 'HELD' AND hold_expires_at <= :now)) AS a, count(*) FILTER (WHERE status = 'HELD' AND hold_expires_at > :now) AS h, count(*) FILTER (WHERE status = 'SOLD') AS s FROM seats WHERE event_id = :e::uuid")
                .param("e", eventId).param("now", Timestamp.from(now)).query((rs, i) -> new Counts(rs.getLong("a"), rs.getLong("h"), rs.getLong("s"))).single();
    }

    // ---- holding (call inside one transaction)
    /** Locks the named seats in seat-id order (so two buyers wanting overlapping sets can never deadlock) and returns them. */
    public List<Seat> lockSeats(String eventId, List<String> ids) {
        return db.sql("SELECT seat_id, price_cents, status, hold_id, hold_expires_at FROM seats WHERE event_id = :e::uuid AND seat_id = ANY(:ids) ORDER BY seat_id FOR UPDATE")
                .param("e", eventId).param("ids", ids.toArray(String[]::new))
                .query((rs, i) -> new Seat(rs.getString("seat_id"), rs.getLong("price_cents"), rs.getString("status"), rs.getString("hold_id"), ts(rs, "hold_expires_at"))).list();
    }

    public void markHeld(String eventId, List<String> ids, String holdId, Instant expires) {
        db.sql("UPDATE seats SET status = 'HELD', hold_id = :h::uuid, hold_expires_at = :x, booking_id = NULL WHERE event_id = :e::uuid AND seat_id = ANY(:ids)")
                .param("h", holdId).param("x", Timestamp.from(expires)).param("e", eventId).param("ids", ids.toArray(String[]::new)).update();
    }

    /** @return false if the buyer already has a live hold in this event (the partial unique index refused) */
    public boolean insertHold(String id, String eventId, String user, List<String> seats, long total, Instant expires, Instant now) {
        try {
            db.sql("INSERT INTO holds (id, event_id, user_id, status, seats, total_cents, expires_at, created_at) VALUES (:id::uuid, :e::uuid, :u, 'ACTIVE', :s, :t, :x, :now)")
                    .param("id", id).param("e", eventId).param("u", user).param("s", seats.toArray(String[]::new)).param("t", total).param("x", Timestamp.from(expires)).param("now", Timestamp.from(now)).update();
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /** The buyer's live hold in this event, locked. */
    public Optional<Hold> liveHoldForUpdate(String eventId, String user) {
        return db.sql("SELECT * FROM holds WHERE event_id = :e::uuid AND user_id = :u AND status IN ('ACTIVE','PAYING') FOR UPDATE").param("e", eventId).param("u", user).query((rs, i) -> hold(rs)).optional();
    }

    public Optional<Hold> hold(String id) {
        return db.sql("SELECT * FROM holds WHERE id = :id::uuid").param("id", id).query((rs, i) -> hold(rs)).optional();
    }

    public Optional<Hold> holdForUpdate(String id) {
        return db.sql("SELECT * FROM holds WHERE id = :id::uuid FOR UPDATE").param("id", id).query((rs, i) -> hold(rs)).optional();
    }

    public void setHoldStatus(String id, String status) {
        db.sql("UPDATE holds SET status = :s WHERE id = :id::uuid").param("s", status).param("id", id).update();
    }

    /** Frees the seats a hold still owns. */
    public int freeSeats(String holdId) {
        return db.sql("UPDATE seats SET status = 'AVAILABLE', hold_id = NULL, hold_expires_at = NULL WHERE hold_id = :h::uuid AND status = 'HELD'").param("h", holdId).update();
    }

    // ---- paying
    /** Protects a hold for the payment (only one payment at a time: from ACTIVE only): PAYING and an expiry of at least {@code protectUntil}. @return the hold, or empty if it is not live or has already run out */
    public Optional<Hold> beginPayment(String holdId, String user, Instant now, Instant protectUntil) {
        Optional<Hold> h = db.sql("UPDATE holds SET status = 'PAYING', expires_at = GREATEST(expires_at, :p) WHERE id = :id::uuid AND user_id = :u AND status = 'ACTIVE' AND expires_at > :now RETURNING *")
                .param("p", Timestamp.from(protectUntil)).param("id", holdId).param("u", user).param("now", Timestamp.from(now)).query((rs, i) -> hold(rs)).optional();
        h.ifPresent(x -> db.sql("UPDATE seats SET hold_expires_at = :x WHERE hold_id = :h::uuid AND status = 'HELD'").param("x", Timestamp.from(x.expiresAt())).param("h", holdId).update());
        return h;
    }

    public int sellSeats(String holdId, String bookingId) {
        return db.sql("UPDATE seats SET status = 'SOLD', booking_id = :b::uuid, hold_id = NULL, hold_expires_at = NULL WHERE hold_id = :h::uuid AND status = 'HELD'").param("b", bookingId).param("h", holdId).update();
    }

    public void insertBooking(String id, Hold h, String paymentRef, Instant now) {
        db.sql("INSERT INTO bookings (id, hold_id, event_id, user_id, seats, total_cents, payment_ref, created_at) VALUES (:id::uuid, :h::uuid, :e::uuid, :u, :s, :t, :p, :now)")
                .param("id", id).param("h", h.id()).param("e", h.eventId()).param("u", h.userId()).param("s", h.seats().toArray(String[]::new)).param("t", h.totalCents()).param("p", paymentRef).param("now", Timestamp.from(now)).update();
    }

    public Optional<Booking> bookingForHold(String holdId) {
        return db.sql("SELECT * FROM bookings WHERE hold_id = :h::uuid").param("h", holdId).query((rs, i) -> booking(rs)).optional();
    }

    public Optional<Booking> booking(String id) {
        return db.sql("SELECT * FROM bookings WHERE id = :id::uuid").param("id", id).query((rs, i) -> booking(rs)).optional();
    }

    public List<Booking> bookingsOf(String user) {
        return db.sql("SELECT * FROM bookings WHERE user_id = :u ORDER BY created_at DESC LIMIT 100").param("u", user).query((rs, i) -> booking(rs)).list();
    }

    // ---- sweeping
    /** Expires holds that ran out and frees their seats, in batches that skip rows other transactions are working on. @return how many holds expired */
    public int sweep(Instant now, int batch) {
        List<String> ids = db.sql("UPDATE holds SET status = 'EXPIRED' WHERE id IN (SELECT id FROM holds WHERE status IN ('ACTIVE','PAYING') AND expires_at <= :now ORDER BY expires_at LIMIT :b FOR UPDATE SKIP LOCKED) RETURNING id::text")
                .param("now", Timestamp.from(now)).param("b", batch).query(String.class).list();
        for (String id : ids) freeSeats(id);
        return ids.size();
    }
}
