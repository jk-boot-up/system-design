package com.jkbootup.urlshortener.clicks;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class ClickRepository {
    record DayCount(LocalDate day, long clicks) {}

    private final JdbcTemplate template;
    private final JdbcClient jdbc;

    ClickRepository(JdbcTemplate template, JdbcClient jdbc) {
        this.template = template;
        this.jdbc = jdbc;
    }

    /** Adds the counts in one transaction (all or nothing), so a failed batch is retried whole. */
    @Transactional
    void add(Map<ClickAggregator.Bucket, Long> counts) {
        List<Map.Entry<ClickAggregator.Bucket, Long>> rows = List.copyOf(counts.entrySet());
        template.batchUpdate("""
                INSERT INTO clicks_daily (key, day, clicks) VALUES (?, ?, ?)
                ON CONFLICT (key, day) DO UPDATE SET clicks = clicks_daily.clicks + EXCLUDED.clicks""",
                rows, 500, (ps, e) -> {
                    ps.setString(1, e.getKey().key());
                    ps.setDate(2, Date.valueOf(e.getKey().day()));
                    ps.setLong(3, e.getValue());
                });
    }

    long total(String key) {
        return jdbc.sql("SELECT COALESCE(SUM(clicks), 0) FROM clicks_daily WHERE key = :key").param("key", key).query(Long.class).single();
    }

    List<DayCount> lastDays(String key, LocalDate from) {
        return jdbc.sql("SELECT day, clicks FROM clicks_daily WHERE key = :key AND day >= :from ORDER BY day")
                .param("key", key).param("from", Date.valueOf(from))
                .query((rs, n) -> new DayCount(rs.getDate("day").toLocalDate(), rs.getLong("clicks"))).list();
    }
}
