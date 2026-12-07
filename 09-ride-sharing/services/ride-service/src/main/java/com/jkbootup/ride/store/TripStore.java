package com.jkbootup.ride.store;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class TripStore {
    public record Trip(String id, String riderId, String driverId, String status, double pickupLat, double pickupLon, double dropoffLat, double dropoffLon,
                       double surge, long estimateCents, Long finalCents, Instant offerExpiresAt, String cancelReason, Instant createdAt) {}

    private final JdbcClient db;

    public TripStore(JdbcClient db) { this.db = db; }

    private static Trip trip(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp exp = rs.getTimestamp("offer_expires_at");
        long fin = rs.getLong("final_cents");
        return new Trip(rs.getString("id"), rs.getString("rider_id"), rs.getString("driver_id"), rs.getString("status"), rs.getDouble("pickup_lat"), rs.getDouble("pickup_lon"),
                rs.getDouble("dropoff_lat"), rs.getDouble("dropoff_lon"), rs.getDouble("surge"), rs.getLong("estimate_cents"), rs.wasNull() ? null : fin,
                exp == null ? null : exp.toInstant(), rs.getString("cancel_reason"), rs.getTimestamp("created_at").toInstant());
    }

    public Optional<Trip> find(String id) {
        return db.sql("SELECT * FROM trips WHERE id = :id::uuid").param("id", id).query((rs, i) -> trip(rs)).optional();
    }

    /** @return false if the rider already has an active trip */
    public boolean insert(String id, String rider, double plat, double plon, String cell, double dlat, double dlon, double surge, long estimate, Instant now) {
        try {
            db.sql("INSERT INTO trips (id, rider_id, status, pickup_lat, pickup_lon, pickup_cell, dropoff_lat, dropoff_lon, surge, estimate_cents, created_at, updated_at) VALUES (:id::uuid, :r, 'SEARCHING', :a, :b, :c, :d, :e, :s, :est, :now, :now)")
                    .param("id", id).param("r", rider).param("a", plat).param("b", plon).param("c", cell).param("d", dlat).param("e", dlon).param("s", surge).param("est", estimate).param("now", Timestamp.from(now)).update();
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /** Offers the trip to the driver. @return false if the driver is already on an active trip (the unique index refused) or the trip is no longer searching */
    public boolean offer(String tripId, String driverId, Instant now, Instant expires) {
        try {
            int n = db.sql("UPDATE trips SET status = 'OFFERED', driver_id = :d, offer_expires_at = :exp, updated_at = :now WHERE id = :id::uuid AND status = 'SEARCHING'")
                    .param("d", driverId).param("exp", Timestamp.from(expires)).param("now", Timestamp.from(now)).param("id", tripId).update();
            if (n == 0) return false;
            db.sql("INSERT INTO trip_offers (trip_id, driver_id, offered_at) VALUES (:t::uuid, :d, :now) ON CONFLICT DO NOTHING").param("t", tripId).param("d", driverId).param("now", Timestamp.from(now)).update();
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    public List<String> offeredDrivers(String tripId) {
        return db.sql("SELECT driver_id FROM trip_offers WHERE trip_id = :t::uuid").param("t", tripId).query(String.class).list();
    }

    /** Moves an OFFERED trip back to SEARCHING (declined, expired), recording the outcome. @return the driver released, if the trip was offered to them */
    public Optional<String> releaseOffer(String tripId, String onlyDriver, String outcome, Instant now) {
        return db.sql("WITH old AS (SELECT driver_id FROM trips WHERE id = :id::uuid AND status = 'OFFERED' AND (:only::text IS NULL OR driver_id = :only) FOR UPDATE) UPDATE trips t SET status = 'SEARCHING', driver_id = NULL, offer_expires_at = NULL, updated_at = :now FROM old WHERE t.id = :id::uuid RETURNING old.driver_id")
                .param("now", Timestamp.from(now)).param("id", tripId).param("only", onlyDriver).query(String.class).optional();
    }

    public boolean transition(String tripId, String driverId, String from, String to, Instant now) {
        return db.sql("UPDATE trips SET status = :to, updated_at = :now WHERE id = :id::uuid AND status = :from AND driver_id = :d").param("to", to).param("from", from).param("now", Timestamp.from(now))
                .param("id", tripId).param("d", driverId).update() == 1;
    }

    public boolean accept(String tripId, String driverId, Instant now) {
        return db.sql("UPDATE trips SET status = 'ACCEPTED', offer_expires_at = NULL, updated_at = :now WHERE id = :id::uuid AND status = 'OFFERED' AND driver_id = :d AND offer_expires_at > :now")
                .param("now", Timestamp.from(now)).param("id", tripId).param("d", driverId).update() == 1;
    }

    public boolean complete(String tripId, String driverId, long finalCents, Instant now) {
        return db.sql("UPDATE trips SET status = 'COMPLETED', final_cents = :f, updated_at = :now WHERE id = :id::uuid AND status = 'IN_PROGRESS' AND driver_id = :d")
                .param("f", finalCents).param("now", Timestamp.from(now)).param("id", tripId).param("d", driverId).update() == 1;
    }

    public boolean cancel(String tripId, String reason, Instant now) {
        return db.sql("UPDATE trips SET status = 'CANCELLED', cancel_reason = :r, offer_expires_at = NULL, updated_at = :now WHERE id = :id::uuid AND status IN ('SEARCHING','OFFERED','ACCEPTED')")
                .param("r", reason).param("now", Timestamp.from(now)).param("id", tripId).update() == 1;
    }

    public boolean markNoDrivers(String tripId, Instant now) {
        return db.sql("UPDATE trips SET status = 'NO_DRIVERS', updated_at = :now WHERE id = :id::uuid AND status = 'SEARCHING'").param("now", Timestamp.from(now)).param("id", tripId).update() == 1;
    }

    public void recordOutcome(String tripId, String driverId, String outcome) {
        db.sql("UPDATE trip_offers SET outcome = :o WHERE trip_id = :t::uuid AND driver_id = :d").param("o", outcome).param("t", tripId).param("d", driverId).update();
    }

    public int openRequestsIn(String cell, Instant since) {
        return db.sql("SELECT count(*) FROM trips WHERE pickup_cell = :c AND status IN ('SEARCHING','OFFERED') AND created_at > :since").param("c", cell).param("since", Timestamp.from(since)).query(Integer.class).single();
    }

    public boolean hasActiveTrip(String driverId) {
        return db.sql("SELECT count(*) FROM trips WHERE driver_id = :d AND status IN ('OFFERED','ACCEPTED','IN_PROGRESS')").param("d", driverId).query(Integer.class).single() > 0;
    }

    public Optional<Trip> currentOffer(String driverId) {
        return db.sql("SELECT * FROM trips WHERE driver_id = :d AND status = 'OFFERED'").param("d", driverId).query((rs, i) -> trip(rs)).optional();
    }

    /** Trips whose offer expired, locked for this sweeper (another node's sweeper skips them). Call inside a transaction. */
    public List<Trip> lockExpiredOffers(Instant now, int limit) {
        return db.sql("SELECT * FROM trips WHERE status = 'OFFERED' AND offer_expires_at < :now ORDER BY offer_expires_at LIMIT :l FOR UPDATE SKIP LOCKED").param("now", Timestamp.from(now)).param("l", limit).query((rs, i) -> trip(rs)).list();
    }
}
