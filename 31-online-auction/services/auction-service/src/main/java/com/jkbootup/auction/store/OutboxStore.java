package com.jkbootup.auction.store;

import java.time.Duration;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Work to do after a commit, kept in the same database so that it is saved together with its cause or not at all. */
@Repository
public class OutboxStore {
    public static final String SETTLEMENT = "settlement", NOTICE = "notice";

    private final JdbcClient jdbc;

    public OutboxStore(JdbcClient jdbc) { this.jdbc = jdbc; }

    public record Entry(long id, String topic, String payload, int attempts) { }

    public void add(String topic, String dedupeKey, String payload) {
        jdbc.sql("INSERT INTO outbox (topic, dedupe_key, payload) VALUES (?, ?, ?)").params(topic, dedupeKey, payload).update();
    }

    /**
     * Takes entries for the length of the lease by moving their next attempt into the future. No lock and no transaction stays
     * open during the delivery; if this node dies, the entry is due again when the lease runs out.
     */
    public List<Entry> claim(String topic, int limit, Duration lease) {
        return jdbc.sql("""
                UPDATE outbox SET attempts = attempts + 1, next_attempt_at = clock_timestamp() + make_interval(secs => ?)
                WHERE id IN (SELECT id FROM outbox WHERE topic = ? AND next_attempt_at <= clock_timestamp() ORDER BY next_attempt_at LIMIT ? FOR UPDATE SKIP LOCKED)
                RETURNING id, topic, payload, attempts""")
            .params(lease.toMillis() / 1000.0, topic, limit)
            .query((rs, n) -> new Entry(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4))).list();
    }

    public void done(long id) { jdbc.sql("DELETE FROM outbox WHERE id = ?").param(id).update(); }

    public void retryIn(long id, Duration wait) {
        jdbc.sql("UPDATE outbox SET next_attempt_at = clock_timestamp() + make_interval(secs => ?) WHERE id = ?")
            .params(wait.toMillis() / 1000.0, id).update();
    }

    public double oldestAgeSeconds() {
        return jdbc.sql("SELECT coalesce(extract(epoch FROM clock_timestamp() - min(created_at)), 0)::float8 FROM outbox").query(Double.class).single();
    }
}
