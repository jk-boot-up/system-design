package com.jkbootup.hotel.store;

import com.jkbootup.hotel.core.RatePlan;
import com.jkbootup.hotel.core.Status;
import com.jkbootup.hotel.core.Stay;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for reservations, idempotency keys, room assignments and the outbox. Transactions belong to the callers. */
@Repository
public class Reservations {
    public record Reservation(UUID id, long hotelId, long roomTypeId, String guest, Stay stay, int rooms, int guests, RatePlan plan, Status status, String currency, long totalCents, long firstNightCents,
                              Instant cancelBy, Instant expiresAt, int attempt, String paymentKey, String paymentRef, long refundCents, String refundState, Instant createdAt) {}

    public record KnownKey(String hash, UUID reservation) {}

    private final JdbcClient db;

    Reservations(JdbcClient db) { this.db = db; }

    private static Timestamp ts(Instant i) { return i == null ? null : Timestamp.from(i); }
    private static Instant at(ResultSet rs, String c) throws SQLException { Timestamp t = rs.getTimestamp(c); return t == null ? null : t.toInstant(); }

    private static Reservation map(ResultSet rs, int i) throws SQLException {
        return new Reservation(rs.getObject("id", UUID.class), rs.getLong("hotel_id"), rs.getLong("room_type_id"), rs.getString("guest"), new Stay(rs.getObject("check_in", LocalDate.class), rs.getObject("check_out", LocalDate.class)),
                rs.getInt("rooms"), rs.getInt("guests"), RatePlan.valueOf(rs.getString("plan")), Status.valueOf(rs.getString("status")), rs.getString("currency"), rs.getLong("total_cents"), rs.getLong("first_night_cents"),
                at(rs, "cancel_by"), at(rs, "expires_at"), rs.getInt("attempt"), rs.getString("payment_key"), rs.getString("payment_ref"), rs.getLong("refund_cents"), rs.getString("refund_state"), at(rs, "created_at"));
    }

    /** One guest's holds are made one after another, so counting them, and looking for a repeated key, needs no other lock. */
    public void lockGuest(String guest) { db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:g, 26))").param("g", guest).query((rs, i) -> 0).list(); }

    public Optional<KnownKey> key(String guest, String key) {
        return db.sql("SELECT request_hash, reservation_id FROM idempotency_keys WHERE guest = :g AND key = :k").param("g", guest).param("k", key)
                .query((rs, i) -> new KnownKey(rs.getString(1), rs.getObject(2, UUID.class))).optional();
    }

    public void rememberKey(String guest, String key, String hash, UUID reservation, Instant now) {
        db.sql("INSERT INTO idempotency_keys VALUES (:g, :k, :h, :r, :n)").param("g", guest).param("k", key).param("h", hash).param("r", reservation).param("n", ts(now)).update();
    }

    public int liveHolds(String guest, Instant now) {
        return db.sql("SELECT count(*) FROM reservations WHERE guest = :g AND (status = 'PAYING' OR (status = 'HELD' AND expires_at > :n))").param("g", guest).param("n", ts(now)).query(Integer.class).single();
    }

    public void insert(Reservation r) {
        db.sql("""
                INSERT INTO reservations (id, hotel_id, room_type_id, guest, check_in, check_out, rooms, guests, plan, status, currency, total_cents, first_night_cents, cancel_by, expires_at, created_at, updated_at)
                VALUES (:id, :h, :t, :g, :ci, :co, :rooms, :guests, :plan, :status, :cur, :total, :first, :cancel, :expires, :now, :now)""")
                .param("id", r.id()).param("h", r.hotelId()).param("t", r.roomTypeId()).param("g", r.guest()).param("ci", Date.valueOf(r.stay().checkIn())).param("co", Date.valueOf(r.stay().checkOut()))
                .param("rooms", r.rooms()).param("guests", r.guests()).param("plan", r.plan().name()).param("status", r.status().name()).param("cur", r.currency()).param("total", r.totalCents()).param("first", r.firstNightCents())
                .param("cancel", ts(r.cancelBy())).param("expires", ts(r.expiresAt())).param("now", ts(r.createdAt())).update();
    }

    public Optional<Reservation> find(UUID id) { return db.sql("SELECT * FROM reservations WHERE id = :id").param("id", id).query(Reservations::map).optional(); }

    /** The row lock is what puts two changes of one reservation (a click and a job, for example) one after the other. */
    public Optional<Reservation> lock(UUID id) { return db.sql("SELECT * FROM reservations WHERE id = :id FOR UPDATE").param("id", id).query(Reservations::map).optional(); }

    public List<Reservation> ofGuest(String guest) { return db.sql("SELECT * FROM reservations WHERE guest = :g ORDER BY created_at DESC LIMIT 50").param("g", guest).query(Reservations::map).list(); }

    /** Changes the status; the caller holds the row lock. */
    public void move(Reservation r, Status to, Instant expiresAt, Instant now) {
        db.sql("UPDATE reservations SET status = :s, expires_at = :e, updated_at = :n WHERE id = :id").param("s", r.status().to(to).name()).param("e", ts(expiresAt)).param("n", ts(now)).param("id", r.id()).update();
    }

    public void startPaying(Reservation r, String key, Instant until, Instant now) {
        db.sql("UPDATE reservations SET status = :s, attempt = attempt + 1, payment_key = :k, expires_at = :e, updated_at = :n WHERE id = :id")
                .param("s", r.status().to(Status.PAYING).name()).param("k", key).param("e", ts(until)).param("n", ts(now)).param("id", r.id()).update();
    }

    public void paid(Reservation r, String reference, Instant now) {
        db.sql("UPDATE reservations SET status = :s, payment_ref = :p, updated_at = :n WHERE id = :id").param("s", r.status().to(Status.CONFIRMED).name()).param("p", reference).param("n", ts(now)).param("id", r.id()).update();
    }

    public void oweRefund(UUID id, long cents) {
        if (cents > 0) db.sql("UPDATE reservations SET refund_cents = :c, refund_state = 'PENDING' WHERE id = :id").param("c", cents).param("id", id).update();
    }

    public void refunded(UUID id) { db.sql("UPDATE reservations SET refund_state = 'DONE' WHERE id = :id AND refund_state = 'PENDING'").param("id", id).update(); }

    public List<Reservation> refundsOwed(int max) { return db.sql("SELECT * FROM reservations WHERE refund_state = 'PENDING' ORDER BY updated_at LIMIT :m").param("m", max).query(Reservations::map).list(); }

    /** Holds or payments whose time is over, oldest first. No lock: whoever acts on one locks it and looks again. */
    public List<UUID> overdue(Status status, Instant now, int max) {
        return db.sql("SELECT id FROM reservations WHERE status = :s AND status IN ('HELD','PAYING') AND expires_at <= :n ORDER BY expires_at LIMIT :m").param("s", status.name()).param("n", ts(now)).param("m", max).query(UUID.class).list();
    }

    public List<UUID> overdueHolds(long roomType, Stay stay, Instant now) {
        return db.sql("SELECT id FROM reservations WHERE status = 'HELD' AND expires_at <= :n AND room_type_id = :t AND check_in < :o AND check_out > :i LIMIT 50")
                .param("n", ts(now)).param("t", roomType).param("o", Date.valueOf(stay.checkOut())).param("i", Date.valueOf(stay.checkIn())).query(UUID.class).list();
    }

    /** Confirmed guests whose arrival day is over where the hotel is. "Now" is one instant; the date it means differs from hotel to hotel. */
    public List<UUID> neverArrived(Instant now, int dayStartsAt, int max) {
        return db.sql("""
                SELECT r.id FROM reservations r JOIN hotels h ON h.id = r.hotel_id
                WHERE r.status = 'CONFIRMED' AND r.check_in < ((CAST(:n AS timestamptz) AT TIME ZONE h.zone) - make_interval(hours => :d))::date ORDER BY r.check_in LIMIT :m""")
                .param("n", ts(now)).param("d", dayStartsAt).param("m", max).query(UUID.class).list();
    }

    // ---- rooms at the front desk

    /** Check-ins of one room type take turns; there are a few an hour, so the wait does not matter. */
    public void lockFrontDesk(long roomType) { db.sql("SELECT id FROM room_types WHERE id = :t FOR UPDATE").param("t", roomType).query((rs, i) -> 0).list(); }

    public List<Long> freeRooms(long roomType, LocalDate from, LocalDate to, int count) {
        return db.sql("SELECT r.id FROM rooms r WHERE r.room_type_id = :t AND NOT EXISTS (SELECT 1 FROM room_assignments a WHERE a.room_id = r.id AND a.stay && daterange(:a, :b)) ORDER BY r.number LIMIT :c")
                .param("t", roomType).param("a", Date.valueOf(from)).param("b", Date.valueOf(to)).param("c", count).query(Long.class).list();
    }

    public void assign(UUID reservation, long room, LocalDate from, LocalDate to) {
        db.sql("INSERT INTO room_assignments (reservation_id, room_id, stay) VALUES (:r, :room, daterange(:a, :b))").param("r", reservation).param("room", room).param("a", Date.valueOf(from)).param("b", Date.valueOf(to)).update();
    }

    public List<String> roomNumbers(UUID reservation) {
        return db.sql("SELECT r.number FROM room_assignments a JOIN rooms r ON r.id = a.room_id WHERE a.reservation_id = :r ORDER BY r.number").param("r", reservation).query(String.class).list();
    }

    public void leaveRooms(UUID reservation, LocalDate on) {
        // Somebody who leaves on the day of arrival leaves an empty range behind; it overlaps nothing.
        db.sql("UPDATE room_assignments SET stay = daterange(lower(stay), GREATEST(lower(stay), LEAST(upper(stay), :d))) WHERE reservation_id = :r").param("d", Date.valueOf(on)).param("r", reservation).update();
    }

    public List<Reservation> upcoming(long roomType, LocalDate from, LocalDate to) {
        return db.sql("SELECT * FROM reservations WHERE room_type_id = :t AND status IN ('CONFIRMED','CHECKED_IN') AND check_in < :b AND check_out > :a ORDER BY check_in, created_at LIMIT 2000")
                .param("t", roomType).param("a", Date.valueOf(from)).param("b", Date.valueOf(to)).query(Reservations::map).list();
    }

    // ---- outbox

    public void event(String type, Reservation r, String payload, Instant now) {
        db.sql("INSERT INTO outbox (event_id, type, reservation, payload, created_at) VALUES (:e, :t, :r, :p, :n)").param("e", UUID.randomUUID()).param("t", type).param("r", r.id()).param("p", payload).param("n", ts(now)).update();
    }

    // ---- the counters against the reservations

    public record Drift(LocalDate night, long roomTypeId, int held, int sold, int heldByReservations, int soldByReservations) {}

    /** Future nights whose counters differ from what the reservations add up to. One statement reads one snapshot, so running bookings do not disturb it. */
    public List<Drift> drift(Instant now) {
        return db.sql("""
                WITH truth AS (
                    SELECT room_type_id, d::date AS night, sum(rooms) FILTER (WHERE status IN ('HELD','PAYING')) AS held, sum(rooms) FILTER (WHERE status IN ('CONFIRMED','CHECKED_IN')) AS sold
                    FROM reservations, generate_series(check_in, check_out - 1, interval '1 day') d
                    WHERE status IN ('HELD','PAYING','CONFIRMED','CHECKED_IN') GROUP BY 1, 2)
                SELECT n.night, n.room_type_id, n.held, n.sold, COALESCE(t.held, 0) AS h, COALESCE(t.sold, 0) AS s
                FROM room_nights n JOIN room_types rt ON rt.id = n.room_type_id JOIN hotels ho ON ho.id = rt.hotel_id LEFT JOIN truth t USING (room_type_id, night)
                WHERE n.night > (CAST(:n AS timestamptz) AT TIME ZONE ho.zone)::date AND (n.held <> COALESCE(t.held, 0) OR n.sold <> COALESCE(t.sold, 0)) ORDER BY 1, 2 LIMIT 100""").param("n", ts(now))
                .query((rs, i) -> new Drift(rs.getObject(1, LocalDate.class), rs.getLong(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6))).list();
    }
}
