package com.jkbootup.typeahead.store;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class QueryStore {
    private final JdbcTemplate jdbc;
    private final JdbcClient db;

    public QueryStore(JdbcTemplate jdbc, JdbcClient db) {
        this.jdbc = jdbc;
        this.db = db;
    }

    /**
     * Adds a batch of search counts. The stored score is a decayed counter: before adding, the old score is aged by the time since its last update
     * (never negative time, so clock skew between nodes cannot inflate it). One statement per batch, one round trip.
     */
    public void add(Map<String, Long> counts, Instant now, double halfLifeSeconds) {
        if (counts.isEmpty()) return;
        String sql = "INSERT INTO query_counts (query, score, total, updated_at) VALUES (?, ?, ?, ?) ON CONFLICT (query) DO UPDATE SET "
                + "score = query_counts.score * power(0.5, GREATEST(0, extract(epoch FROM (EXCLUDED.updated_at - query_counts.updated_at))) / " + Double.toString(halfLifeSeconds) + ") + EXCLUDED.score, "
                + "total = query_counts.total + EXCLUDED.total, updated_at = GREATEST(EXCLUDED.updated_at, query_counts.updated_at)";
        List<Map.Entry<String, Long>> rows = new ArrayList<>(counts.entrySet());
        jdbc.batchUpdate(sql, rows, 500, (ps, e) -> {
            ps.setString(1, e.getKey());
            ps.setDouble(2, e.getValue());
            ps.setLong(3, e.getValue());
            ps.setTimestamp(4, Timestamp.from(now));
        });
    }

    /** Changes whenever a count is written or the blocklist changes; equal on every node that sees the same data. */
    public String dataVersion() {
        return db.sql("SELECT (SELECT count(*) FROM query_counts) || ':' || (SELECT coalesce(extract(epoch FROM max(updated_at)), 0) FROM query_counts) || ':' || "
                + "(SELECT count(*) FROM blocked_terms) || ':' || (SELECT coalesce(md5(string_agg(term, ',' ORDER BY term)), '') FROM blocked_terms)").query(String.class).single();
    }

    /** Streams every query whose popularity, aged to {@code now}, is at least {@code minScore}. */
    public void streamEffective(Instant now, double halfLifeSeconds, double minScore, BiConsumer<String, Double> sink) {
        String sql = "SELECT query, score * power(0.5, GREATEST(0, extract(epoch FROM (? - updated_at))) / ?) AS s FROM query_counts "
                + "WHERE score * power(0.5, GREATEST(0, extract(epoch FROM (? - updated_at))) / ?) >= ?";
        jdbc.query(con -> {
            var ps = con.prepareStatement(sql);
            ps.setFetchSize(5000);
            ps.setTimestamp(1, Timestamp.from(now));
            ps.setDouble(2, halfLifeSeconds);
            ps.setTimestamp(3, Timestamp.from(now));
            ps.setDouble(4, halfLifeSeconds);
            ps.setDouble(5, minScore);
            return ps;
        }, rs -> { sink.accept(rs.getString(1), rs.getDouble(2)); });
    }

    public Set<String> blocked() { return Set.copyOf(db.sql("SELECT term FROM blocked_terms").query(String.class).list()); }

    public void block(String term, String by, Instant now) {
        db.sql("INSERT INTO blocked_terms (term, added_by, created_at) VALUES (:t, :b, :now) ON CONFLICT DO NOTHING").param("t", term).param("b", by).param("now", Timestamp.from(now)).update();
    }

    public boolean unblock(String term) { return db.sql("DELETE FROM blocked_terms WHERE term = :t").param("t", term).update() > 0; }

    public long rows() { return db.sql("SELECT count(*) FROM query_counts").query(Long.class).single(); }
}
