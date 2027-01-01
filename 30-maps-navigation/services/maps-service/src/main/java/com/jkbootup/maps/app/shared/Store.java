package com.jkbootup.maps.app.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/** All SQL of the system. */
@Repository
public class Store {
    public record Closure(String id, List<Integer> roads, String reason, Instant createdAt, Instant removedAt) {}
    public record Accuracy(long trips, Double meanAbsoluteErrorPercent, Double medianErrorPercent, Double p90AbsoluteErrorPercent) {}

    private final JdbcTemplate db;

    public Store(JdbcTemplate db) { this.db = db; }

    // ---------- usual speeds ----------
    public boolean hasProfile(String edition) {
        return db.queryForObject("SELECT count(*) FROM usual_speed WHERE edition = ?", Integer.class, edition) == 168;
    }

    public void saveProfileRow(String edition, int slot, byte[] kmh) {
        db.update("INSERT INTO usual_speed (edition, slot, kmh) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", edition, slot, kmh);
    }

    /** All 168 rows, or null when they are not complete yet. */
    public byte[][] profile(String edition, int roads) {
        byte[][] rows = new byte[168][];
        db.query("SELECT slot, kmh FROM usual_speed WHERE edition = ?", rs -> { rows[rs.getInt(1)] = rs.getBytes(2); }, edition);
        for (byte[] r : rows) if (r == null || r.length != roads) return null;
        return rows;
    }

    // ---------- closures ----------
    /** @return false when the id already exists; the row is then unchanged */
    public boolean addClosure(String id, String edition, List<Integer> roads, String reason) {
        return db.update(c -> {
            var s = c.prepareStatement("INSERT INTO closure (id, edition, roads, reason) VALUES (?, ?, ?, ?) ON CONFLICT (id) DO NOTHING");
            Array a = c.createArrayOf("integer", roads.toArray());
            s.setString(1, id);
            s.setString(2, edition);
            s.setArray(3, a);
            s.setString(4, reason);
            return s;
        }) == 1;
    }

    public boolean removeClosure(String id) {
        return db.update("UPDATE closure SET removed_at = coalesce(removed_at, now()) WHERE id = ?", id) == 1;
    }

    public Optional<Closure> closure(String id) {
        return db.query("SELECT id, roads, reason, created_at, removed_at FROM closure WHERE id = ?", (rs, n) -> closure(rs), id).stream().findFirst();
    }

    public List<Closure> activeClosures(String edition) {
        return db.query("SELECT id, roads, reason, created_at, removed_at FROM closure WHERE edition = ? AND removed_at IS NULL ORDER BY id", (rs, n) -> closure(rs), edition);
    }

    private static Closure closure(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp removed = rs.getTimestamp(5);
        return new Closure(rs.getString(1), List.of((Integer[]) rs.getArray(2).getArray()), rs.getString(3), rs.getTimestamp(4).toInstant(), removed == null ? null : removed.toInstant());
    }

    // ---------- arrivals ----------
    public void saveTrip(UUID id, int metres, int predicted, int actual) {
        db.update("INSERT INTO trip_result (trip_id, metres, predicted_seconds, actual_seconds) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING", id, metres, predicted, actual);
    }

    public Accuracy accuracyOfLastHour() {
        return db.queryForObject("""
                SELECT count(*), avg(abs(e)), percentile_cont(0.5) WITHIN GROUP (ORDER BY e), percentile_cont(0.9) WITHIN GROUP (ORDER BY abs(e))
                FROM (SELECT 100.0 * (predicted_seconds - actual_seconds) / actual_seconds AS e FROM trip_result WHERE arrived_at > now() - interval '1 hour') t""",
                (rs, n) -> new Accuracy(rs.getLong(1), number(rs, 2), number(rs, 3), number(rs, 4)));
    }

    private static Double number(java.sql.ResultSet rs, int column) throws java.sql.SQLException {
        double d = rs.getDouble(column);
        return rs.wasNull() ? null : Math.round(d * 10) / 10.0;
    }
}
