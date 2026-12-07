package com.jkbootup.video.service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class VideoStore {
    public record Video(String id, String ownerId, String title, String status, Long sourceBytes, Integer width, Integer height, Double durationS, String renditions,
                        int attempts, String error, Instant createdAt) {}

    private final JdbcClient db;

    VideoStore(JdbcClient db) { this.db = db; }

    private static Video map(java.sql.ResultSet rs) throws java.sql.SQLException {
        long sb = rs.getLong("source_bytes"); boolean sbNull = rs.wasNull();
        int w = rs.getInt("width"); boolean wNull = rs.wasNull();
        int h = rs.getInt("height");
        double d = rs.getDouble("duration_s"); boolean dNull = rs.wasNull();
        return new Video(rs.getString("id"), rs.getString("owner_id"), rs.getString("title"), rs.getString("status"), sbNull ? null : sb, wNull ? null : w, wNull ? null : h,
                dNull ? null : d, rs.getString("renditions"), rs.getInt("attempts"), rs.getString("error"), rs.getTimestamp("created_at").toInstant());
    }

    public void create(String id, String owner, String title, Instant now) {
        db.sql("INSERT INTO videos (id, owner_id, title, status, created_at, updated_at) VALUES (:id::uuid, :o, :t, 'UPLOADING', :n, :n)")
                .param("id", id).param("o", owner).param("t", title).param("n", Timestamp.from(now)).update();
    }

    public Optional<Video> find(String id) {
        return db.sql("SELECT * FROM videos WHERE id = :id::uuid").param("id", id).query((rs, i) -> map(rs)).optional();
    }

    public List<Video> byOwner(String owner, int limit) {
        return db.sql("SELECT * FROM videos WHERE owner_id = :o ORDER BY created_at DESC LIMIT :l").param("o", owner).param("l", limit).query((rs, i) -> map(rs)).list();
    }

    /** UPLOADING -> QUEUED, once. @return false if the video is not waiting for its upload (a second upload is refused) */
    public boolean uploaded(String id, long bytes, Instant now) {
        return db.sql("UPDATE videos SET status = 'QUEUED', source_bytes = :b, updated_at = :n WHERE id = :id::uuid AND status = 'UPLOADING'")
                .param("b", bytes).param("n", Timestamp.from(now)).param("id", id).update() == 1;
    }

    /** Takes the oldest queued video, or one whose worker's lease ran out (the worker died). Several workers can call this at once: each gets a different row. */
    public Optional<Video> claim(Instant now, Duration lease) {
        return db.sql("""
                UPDATE videos SET status = 'PROCESSING', attempts = attempts + 1, lease_until = :lease, updated_at = :n
                WHERE id = (SELECT id FROM videos WHERE status = 'QUEUED' OR (status = 'PROCESSING' AND lease_until < :n)
                            ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING *""").param("lease", Timestamp.from(now.plus(lease))).param("n", Timestamp.from(now)).query((rs, i) -> map(rs)).optional();
    }

    public boolean ready(String id, int w, int h, double duration, String renditions, Instant now) {
        return db.sql("UPDATE videos SET status = 'READY', width = :w, height = :h, duration_s = :d, renditions = :r, lease_until = NULL, error = NULL, updated_at = :n WHERE id = :id::uuid AND status = 'PROCESSING'")
                .param("w", w).param("h", h).param("d", duration).param("r", renditions).param("n", Timestamp.from(now)).param("id", id).update() == 1;
    }

    /** Put back in the queue for another try, or give up. */
    public void failed(String id, String error, boolean final_, int maxAttempts, Instant now) {
        db.sql("UPDATE videos SET status = CASE WHEN :final OR attempts >= :max THEN 'FAILED' ELSE 'QUEUED' END, error = :e, lease_until = NULL, updated_at = :n WHERE id = :id::uuid AND status = 'PROCESSING'")
                .param("final", final_).param("max", maxAttempts).param("e", error.length() > 500 ? error.substring(0, 500) : error).param("n", Timestamp.from(now)).param("id", id).update();
    }

    public boolean delete(String id, String owner) {
        return db.sql("DELETE FROM videos WHERE id = :id::uuid AND owner_id = :o").param("id", id).param("o", owner).update() == 1;
    }
}
