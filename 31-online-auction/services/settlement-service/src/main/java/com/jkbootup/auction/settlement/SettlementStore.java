package com.jkbootup.auction.settlement;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class SettlementStore {
    enum Status { DUE, PAID, UNPAID }

    record Order(long auctionId, String buyer, String seller, long amount, String title, Instant soldAt) { }

    record Settlement(long auctionId, String buyer, String seller, long amount, String title, Instant soldAt, Status status, int attempts,
                      Instant nextAttemptAt, String chargeId, String lastError) { }

    private final JdbcClient jdbc;

    SettlementStore(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** @return false when the order was here before */
    boolean accept(Order o) {
        return jdbc.sql("""
                INSERT INTO settlement (auction_id, buyer, seller, amount, title, sold_at, status, next_attempt_at)
                VALUES (?, ?, ?, ?, ?, ?, 'DUE', clock_timestamp()) ON CONFLICT (auction_id) DO NOTHING""")
            .params(o.auctionId(), o.buyer(), o.seller(), o.amount(), o.title(), o.soldAt().atOffset(ZoneOffset.UTC)).update() == 1;
    }

    Optional<Settlement> find(long auctionId) {
        return jdbc.sql("SELECT * FROM settlement WHERE auction_id = ?").param(auctionId).query(SettlementStore::row).optional();
    }

    /** Takes due settlements for the length of the lease. If this worker dies, they become due again; the provider's key prevents a second charge. */
    List<Settlement> claim(int limit, Duration lease) {
        return jdbc.sql("""
                UPDATE settlement SET next_attempt_at = clock_timestamp() + make_interval(secs => ?)
                WHERE auction_id IN (SELECT auction_id FROM settlement WHERE status = 'DUE' AND next_attempt_at <= clock_timestamp()
                                     ORDER BY next_attempt_at LIMIT ? FOR UPDATE SKIP LOCKED)
                RETURNING *""").params(lease.toMillis() / 1000.0, limit).query(SettlementStore::row).list();
    }

    void paid(long auctionId, String chargeId) {
        jdbc.sql("UPDATE settlement SET status = 'PAID', charge_id = ?, attempts = attempts + 1, last_error = NULL WHERE auction_id = ? AND status = 'DUE'")
            .params(chargeId, auctionId).update();
    }

    /** Counts a clear refusal; after the last one people take over. */
    void declined(long auctionId, String reason, int maxDeclines, Duration wait) {
        jdbc.sql("""
                UPDATE settlement SET attempts = attempts + 1, last_error = ?, next_attempt_at = clock_timestamp() + make_interval(secs => ?),
                       status = CASE WHEN attempts + 1 >= ? THEN 'UNPAID' ELSE 'DUE' END
                WHERE auction_id = ? AND status = 'DUE'""").params(reason, wait.toMillis() / 1000.0, maxDeclines, auctionId).update();
    }

    /** No clear answer: not counted as a refusal, tried again with the same key when the lease is over. */
    void unclear(long auctionId, String error) {
        jdbc.sql("UPDATE settlement SET last_error = ? WHERE auction_id = ? AND status = 'DUE'").params(error, auctionId).update();
    }

    private static Settlement row(ResultSet rs, int n) throws SQLException {
        return new Settlement(rs.getLong("auction_id"), rs.getString("buyer"), rs.getString("seller"), rs.getLong("amount"), rs.getString("title"),
            rs.getObject("sold_at", OffsetDateTime.class).toInstant(), Status.valueOf(rs.getString("status")), rs.getInt("attempts"),
            rs.getObject("next_attempt_at", OffsetDateTime.class).toInstant(), rs.getString("charge_id"), rs.getString("last_error"));
    }
}
