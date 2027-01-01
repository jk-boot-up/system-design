package com.jkbootup.adclicks.aggregator.store;

import com.jkbootup.adclicks.aggregator.core.Checkpoint;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.AdMinute;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Rejection;
import com.jkbootup.adclicks.aggregator.core.PartitionAggregator;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.OptionalLong;
import javax.sql.DataSource;

/** Saves counts and log position together, and makes sure that only the present owner of a partition can do so. */
public final class CheckpointStore implements Checkpoints {
    /** @param watermark {@link PartitionAggregator#NO_TIME} when the partition was never read */
    public record Progress(int partition, long epoch, long nextOffset, long watermark, long maxReceivedAt) {}

    /** Another worker has taken the partition. What this worker still has in memory was or will be counted by the other one. */
    public static final class Fenced extends RuntimeException {
        Fenced(String message) {
            super(message);
        }
    }

    private final DataSource db;

    public CheckpointStore(DataSource db) {
        this.db = db;
    }

    /** Takes the partition. From this moment every checkpoint of an earlier owner fails, however slow or confused that owner is. */
    @Override
    public Progress claim(int partition, String owner) throws SQLException {
        try (Connection c = db.getConnection(); PreparedStatement s = c.prepareStatement("""
                INSERT INTO partition_progress AS p (source_partition, owner, epoch) VALUES (?, ?, 1)
                ON CONFLICT (source_partition) DO UPDATE SET epoch = p.epoch + 1, owner = excluded.owner, updated_at = now()
                RETURNING epoch, next_offset, watermark_ms, max_received_ms""")) {
            s.setInt(1, partition);
            s.setString(2, owner);
            try (ResultSet r = s.executeQuery()) {
                r.next();
                return new Progress(partition, r.getLong(1), r.getLong(2), timeOf(r, 3), timeOf(r, 4));
            }
        }
    }

    private static long timeOf(ResultSet r, int column) throws SQLException {
        long v = r.getLong(column);
        return r.wasNull() ? PartitionAggregator.NO_TIME : v;
    }

    /**
     * One transaction: move the position, add the counts. The position moves only if it is where this checkpoint starts and the epoch is
     * still ours; the row lock it takes also holds back a new owner until this transaction has ended.
     *
     * <p>Safe to repeat: when the answer to a commit was lost, the second try finds its own work and returns.
     */
    @Override
    public void save(Checkpoint cp) throws SQLException {
        try (Connection c = db.getConnection()) {
            c.setAutoCommit(false);
            try {
                if (!advance(c, cp)) {
                    c.rollback();
                    if (alreadySaved(c, cp)) return;
                    throw new Fenced("partition " + cp.partition() + ": epoch " + cp.epoch() + " no longer owns it");
                }
                addValid(c, cp);
                addRejected(c, cp);
                addPoison(c, cp);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                try {
                    c.rollback();
                } catch (SQLException again) {
                    e.addSuppressed(again);
                }
                throw e;
            }
        }
    }

    private static boolean advance(Connection c, Checkpoint cp) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("""
                UPDATE partition_progress SET next_offset = ?, watermark_ms = ?, max_received_ms = ?, updated_at = now()
                 WHERE source_partition = ? AND epoch = ? AND next_offset = ?""")) {
            s.setLong(1, cp.nextOffset());
            setTime(s, 2, cp.watermark());
            setTime(s, 3, cp.maxReceivedAt());
            s.setInt(4, cp.partition());
            s.setLong(5, cp.epoch());
            s.setLong(6, cp.expectedOffset());
            return s.executeUpdate() == 1;
        }
    }

    private static void setTime(PreparedStatement s, int index, long time) throws SQLException {
        if (time == PartitionAggregator.NO_TIME) s.setNull(index, java.sql.Types.BIGINT);
        else s.setLong(index, time);
    }

    private static boolean alreadySaved(Connection c, Checkpoint cp) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                "SELECT 1 FROM partition_progress WHERE source_partition = ? AND epoch = ? AND next_offset = ? AND next_offset > ?")) {
            s.setInt(1, cp.partition());
            s.setLong(2, cp.epoch());
            s.setLong(3, cp.nextOffset());
            s.setLong(4, cp.expectedOffset());
            boolean saved = s.executeQuery().next();
            c.rollback();
            return saved;
        }
    }

    /** One statement for all rows: the arrays travel in one message instead of one message for each row. */
    private static void addValid(Connection c, Checkpoint cp) throws SQLException {
        if (cp.valid().isEmpty()) return;
        int n = cp.valid().size(), i = 0;
        String[] ads = new String[n];
        Long[] windows = new Long[n], clicks = new Long[n], spend = new Long[n];
        for (var e : cp.valid().entrySet()) {
            AdMinute key = e.getKey();
            ads[i] = key.adId();
            windows[i] = key.windowStart() / 1000;
            clicks[i] = e.getValue().clicks();
            spend[i++] = e.getValue().spendMicros();
        }
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO click_minute AS m (ad_id, window_start, source_partition, clicks, spend_micros)
                SELECT a, to_timestamp(w), ?, n, s FROM unnest(?, ?, ?, ?) AS t(a, w, n, s)
                ON CONFLICT (ad_id, window_start, source_partition)
                DO UPDATE SET clicks = m.clicks + excluded.clicks, spend_micros = m.spend_micros + excluded.spend_micros""")) {
            s.setInt(1, cp.partition());
            s.setArray(2, c.createArrayOf("text", ads));
            s.setArray(3, c.createArrayOf("bigint", windows));
            s.setArray(4, c.createArrayOf("bigint", clicks));
            s.setArray(5, c.createArrayOf("bigint", spend));
            s.executeUpdate();
        }
    }

    private static void addRejected(Connection c, Checkpoint cp) throws SQLException {
        if (cp.rejected().isEmpty()) return;
        int n = cp.rejected().size(), i = 0;
        String[] ads = new String[n], reasons = new String[n];
        Long[] windows = new Long[n], clicks = new Long[n];
        for (var e : cp.rejected().entrySet()) {
            Rejection key = e.getKey();
            ads[i] = key.adId();
            windows[i] = key.windowStart() / 1000;
            reasons[i] = key.verdict().name();
            clicks[i++] = e.getValue();
        }
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO click_rejected_minute AS m (ad_id, window_start, source_partition, reason, clicks)
                SELECT a, to_timestamp(w), ?, r, n FROM unnest(?, ?, ?, ?) AS t(a, w, r, n)
                ON CONFLICT (ad_id, window_start, source_partition, reason) DO UPDATE SET clicks = m.clicks + excluded.clicks""")) {
            s.setInt(1, cp.partition());
            s.setArray(2, c.createArrayOf("text", ads));
            s.setArray(3, c.createArrayOf("bigint", windows));
            s.setArray(4, c.createArrayOf("text", reasons));
            s.setArray(5, c.createArrayOf("bigint", clicks));
            s.executeUpdate();
        }
    }

    private static void addPoison(Connection c, Checkpoint cp) throws SQLException {
        if (cp.poison().isEmpty()) return;
        try (PreparedStatement s = c.prepareStatement("INSERT INTO poison_record (source_partition, log_offset, error, payload) VALUES (?, ?, ?, ?)")) {
            for (var p : cp.poison()) {
                s.setInt(1, cp.partition());
                s.setLong(2, p.offset());
                s.setString(3, p.error());
                s.setBytes(4, p.payload());
                s.addBatch();
            }
            s.executeBatch();
        }
    }

    /** The time up to which every partition is complete, or empty when one of them was never read. */
    public OptionalLong finalUpTo(int partitions) throws SQLException {
        try (Connection c = db.getConnection(); PreparedStatement s = c.prepareStatement(
                "SELECT min(watermark_ms), count(watermark_ms) FROM partition_progress"); ResultSet r = s.executeQuery()) {
            r.next();
            return r.getInt(2) < partitions ? OptionalLong.empty() : OptionalLong.of(r.getLong(1));
        }
    }
}
