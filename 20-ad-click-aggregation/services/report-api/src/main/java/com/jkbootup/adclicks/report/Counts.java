package com.jkbootup.adclicks.report;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All questions to the database. They go through the views, which know whether the stream or a replay is in force for a minute. */
@Repository
class Counts {
    record Point(Instant start, long clicks, long spendMicros, boolean isFinal, String source) {}

    record Total(long clicks, long spendMicros) {}

    record Reason(String reason, long clicks) {}

    record AdTotal(String adId, long clicks, long spendMicros) {}

    record PartitionState(int partition, String owner, long epoch, long nextOffset, Instant watermark, Instant updatedAt) {}

    record Run(long runId, Instant from, Instant to, String status, String reason, long rawRecords, long clicksBefore, long clicksAfter, Instant finishedAt) {}

    record Difference(String adId, long stream, long replay, long difference) {}

    private final JdbcClient db;
    private final ReportProperties settings;

    Counts(JdbcClient db, ReportProperties settings) {
        this.db = db;
        this.settings = settings;
    }

    /** The end of the last minute that no live click can change any more: the watermark of the partition that is furthest behind. */
    Optional<Instant> finalUpTo() {
        return db.sql("SELECT min(watermark_ms) FROM partition_progress HAVING count(watermark_ms) >= ?").param(settings.partitions())
                .query((r, _) -> Instant.ofEpochMilli(Math.floorDiv(r.getLong(1), 60_000L) * 60_000)).optional();
    }

    List<Point> series(String adId, Range range, Optional<Instant> finalUpTo) {
        return db.sql("""
                SELECT date_trunc(?, window_start, 'UTC') AS start, sum(clicks)::bigint, sum(spend_micros)::bigint,
                       CASE WHEN count(DISTINCT source) = 1 THEN min(source) ELSE 'MIXED' END
                  FROM ad_minute WHERE ad_id = ? AND window_start >= ? AND window_start < ? GROUP BY 1 ORDER BY 1""")
                .params(range.step() == java.time.temporal.ChronoUnit.HOURS ? "hour" : "minute", adId, at(range.from()), at(range.to()))
                .query((r, _) -> {
                    Instant start = r.getTimestamp(1).toInstant();
                    boolean done = finalUpTo.isPresent() && !start.plus(1, range.step()).isAfter(finalUpTo.get());
                    return new Point(start, r.getLong(2), r.getLong(3), done, r.getString(4));
                }).list();
    }

    Total total(String adId, Instant from, Instant to) {
        return db.sql("SELECT coalesce(sum(clicks), 0)::bigint, coalesce(sum(spend_micros), 0)::bigint FROM ad_minute WHERE ad_id = ? AND window_start >= ? AND window_start < ?")
                .params(adId, at(from), at(to)).query((r, _) -> new Total(r.getLong(1), r.getLong(2))).single();
    }

    List<Reason> rejections(String adId, Instant from, Instant to) {
        return db.sql("""
                SELECT reason, sum(clicks)::bigint FROM ad_rejected_minute WHERE ad_id = ? AND window_start >= ? AND window_start < ?
                 GROUP BY reason ORDER BY 2 DESC, 1""")
                .params(adId, at(from), at(to)).query((r, _) -> new Reason(r.getString(1), r.getLong(2))).list();
    }

    List<AdTotal> top(Caller caller, Instant from, Instant to, int limit) {
        return db.sql("""
                SELECT ad_id, sum(clicks)::bigint, sum(spend_micros)::bigint FROM ad_minute
                 WHERE window_start >= ? AND window_start < ? AND ad_id LIKE ? GROUP BY ad_id ORDER BY 2 DESC, 1 LIMIT ?""")
                .params(at(from), at(to), caller.adPattern(), limit).query((r, _) -> new AdTotal(r.getString(1), r.getLong(2), r.getLong(3))).list();
    }

    List<PartitionState> partitions() {
        return db.sql("SELECT source_partition, owner, epoch, next_offset, watermark_ms, updated_at FROM partition_progress ORDER BY 1").query((r, _) -> {
            long w = r.getLong(5);
            return new PartitionState(r.getInt(1), r.getString(2), r.getLong(3), r.getLong(4), r.wasNull() ? null : Instant.ofEpochMilli(w), r.getTimestamp(6).toInstant());
        }).list();
    }

    List<Run> runs(int limit) {
        return db.sql("""
                SELECT run_id, range_start, range_end, status, reason, raw_records, clicks_before, clicks_after, finished_at
                  FROM replay_run ORDER BY run_id DESC LIMIT ?""").param(limit)
                .query((r, _) -> new Run(r.getLong(1), r.getTimestamp(2).toInstant(), r.getTimestamp(3).toInstant(), r.getString(4), r.getString(5), r.getLong(6),
                        r.getLong(7), r.getLong(8), r.getTimestamp(9) == null ? null : r.getTimestamp(9).toInstant())).list();
    }

    /** Stream and replay side by side, for the same minutes. The live counts are never deleted by a replay, so this works at any later time. */
    List<Difference> differences(long runId, int limit) {
        return db.sql("""
                WITH run AS (SELECT range_start, range_end FROM replay_run WHERE run_id = :run),
                     s AS (SELECT ad_id, sum(clicks)::bigint AS n FROM click_minute, run WHERE window_start >= range_start AND window_start < range_end GROUP BY ad_id),
                     r AS (SELECT ad_id, sum(clicks)::bigint AS n FROM replay_minute WHERE run_id = :run GROUP BY ad_id)
                SELECT ad_id, coalesce(s.n, 0), coalesce(r.n, 0) FROM s FULL JOIN r USING (ad_id)
                 WHERE coalesce(s.n, 0) <> coalesce(r.n, 0) ORDER BY abs(coalesce(r.n, 0) - coalesce(s.n, 0)) DESC, ad_id LIMIT :limit""")
                .param("run", runId).param("limit", limit)
                .query((r, _) -> new Difference(r.getString(1), r.getLong(2), r.getLong(3), r.getLong(3) - r.getLong(2))).list();
    }

    private static Timestamp at(Instant i) {
        return Timestamp.from(i);
    }
}
