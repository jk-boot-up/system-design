package com.jkbootup.adclicks.aggregator.store;

import com.jkbootup.adclicks.aggregator.core.Checkpoint.AdMinute;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Rejection;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Tally;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

/** Writes the result of a replay beside the live counts and switches readers over in one step. */
public final class ReplayStore implements AutoCloseable {
    private static final long LOCK = 0x61642D636C69636BL;      // "ad-click"
    private static final int BATCH = 10_000;

    private final Connection c;

    /** One replay at a time. The lock belongs to the connection, so a replay that dies gives it back. */
    public ReplayStore(DataSource db) throws SQLException {
        c = db.getConnection();
        try (PreparedStatement s = c.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            s.setLong(1, LOCK);
            ResultSet r = s.executeQuery();
            r.next();
            if (!r.getBoolean(1)) {
                c.close();
                throw new IllegalStateException("another replay is running");
            }
        }
        // We hold the lock, so a run that is still marked as running has died. Its rows were never visible to a reader.
        run("DELETE FROM replay_minute WHERE run_id IN (SELECT run_id FROM replay_run WHERE status = 'RUNNING')");
        run("DELETE FROM replay_rejected_minute WHERE run_id IN (SELECT run_id FROM replay_run WHERE status = 'RUNNING')");
        run("UPDATE replay_run SET status = 'FAILED', finished_at = now() WHERE status = 'RUNNING'");
    }

    private void run(String sql) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            s.execute();
        }
    }

    public long begin(long from, long to, String reason) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO replay_run (range_start, range_end, status, reason)
                VALUES (to_timestamp(?), to_timestamp(?), 'RUNNING', ?) RETURNING run_id""")) {
            s.setLong(1, from / 1000);
            s.setLong(2, to / 1000);
            s.setString(3, reason);
            ResultSet r = s.executeQuery();
            r.next();
            return r.getLong(1);
        }
    }

    public void write(long run, Map<AdMinute, Tally> valid, Map<Rejection, Long> rejected) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                "INSERT INTO replay_minute (run_id, ad_id, window_start, clicks, spend_micros) VALUES (?, ?, to_timestamp(?), ?, ?)")) {
            int n = 0;
            for (var e : valid.entrySet()) {
                s.setLong(1, run);
                s.setString(2, e.getKey().adId());
                s.setLong(3, e.getKey().windowStart() / 1000);
                s.setLong(4, e.getValue().clicks());
                s.setLong(5, e.getValue().spendMicros());
                s.addBatch();
                if (++n % BATCH == 0) s.executeBatch();
            }
            s.executeBatch();
        }
        try (PreparedStatement s = c.prepareStatement(
                "INSERT INTO replay_rejected_minute (run_id, ad_id, window_start, reason, clicks) VALUES (?, ?, to_timestamp(?), ?, ?)")) {
            int n = 0;
            for (var e : rejected.entrySet()) {
                s.setLong(1, run);
                s.setString(2, e.getKey().adId());
                s.setLong(3, e.getKey().windowStart() / 1000);
                s.setString(4, e.getKey().verdict().name());
                s.setLong(5, e.getValue());
                s.addBatch();
                if (++n % BATCH == 0) s.executeBatch();
            }
            s.executeBatch();
        }
    }

    /** What readers see now for the range. */
    public long clicksInForce(long from, long to) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                "SELECT coalesce(sum(clicks), 0) FROM ad_minute WHERE window_start >= to_timestamp(?) AND window_start < to_timestamp(?)")) {
            s.setLong(1, from / 1000);
            s.setLong(2, to / 1000);
            ResultSet r = s.executeQuery();
            r.next();
            return r.getLong(1);
        }
    }

    public void hold(long run, long raw, long before, long after) throws SQLException {
        finish(run, "HELD", raw, before, after);
    }

    public void fail(long run) throws SQLException {
        finish(run, "FAILED", 0, 0, 0);
    }

    /** All minutes of the range change together: a reader sees the old bill or the new bill, never half of each. */
    public void publish(long run, long from, long to, long raw, long before, long after) throws SQLException {
        c.setAutoCommit(false);
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO published_minute (window_start, run_id)
                SELECT m, ? FROM generate_series(to_timestamp(?), to_timestamp(?), interval '1 minute') AS m
                ON CONFLICT (window_start) DO UPDATE SET run_id = excluded.run_id""")) {
            s.setLong(1, run);
            s.setLong(2, from / 1000);
            s.setLong(3, to / 1000 - 60);
            s.executeUpdate();
            finish(run, "PUBLISHED", raw, before, after);
            c.commit();
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    private void finish(long run, String status, long raw, long before, long after) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("""
                UPDATE replay_run SET status = ?, raw_records = ?, clicks_before = ?, clicks_after = ?, finished_at = now() WHERE run_id = ?""")) {
            s.setString(1, status);
            s.setLong(2, raw);
            s.setLong(3, before);
            s.setLong(4, after);
            s.setLong(5, run);
            s.executeUpdate();
        }
    }

    /** The ads whose clicks change most, for the person who reads the output. */
    public List<String> largestChanges(long run, long from, long to, int limit) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("""
                SELECT ad_id, coalesce(b.n, 0), coalesce(a.n, 0) FROM
                  (SELECT ad_id, sum(clicks) AS n FROM ad_minute WHERE window_start >= to_timestamp(?) AND window_start < to_timestamp(?) GROUP BY ad_id) b
                  FULL JOIN (SELECT ad_id, sum(clicks) AS n FROM replay_minute WHERE run_id = ? GROUP BY ad_id) a USING (ad_id)
                 WHERE coalesce(a.n, 0) <> coalesce(b.n, 0)
                 ORDER BY abs(coalesce(a.n, 0) - coalesce(b.n, 0)) DESC, ad_id LIMIT ?""")) {
            s.setLong(1, from / 1000);
            s.setLong(2, to / 1000);
            s.setLong(3, run);
            s.setInt(4, limit);
            ResultSet r = s.executeQuery();
            List<String> lines = new ArrayList<>();
            while (r.next()) lines.add("%-32s %8d -> %8d  (%+d)".formatted(r.getString(1), r.getLong(2), r.getLong(3), r.getLong(3) - r.getLong(2)));
            return lines;
        }
    }

    @Override
    public void close() throws SQLException {
        // The pool keeps the connection open, so the lock has to be given back by hand.
        run("SELECT pg_advisory_unlock_all()");
        c.close();
    }
}
