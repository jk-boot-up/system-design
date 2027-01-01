package com.jkbootup.auction.store;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class NoticeStore {
    public enum Kind { OUTBID, WON, ITEM_SOLD, ITEM_UNSOLD }

    private final JdbcClient jdbc;

    public NoticeStore(JdbcClient jdbc) { this.jdbc = jdbc; }

    public record Notice(String user, long auctionId, Kind kind, long seq, long price) { }

    public record Line(long auctionId, String title, Kind kind, long price, Instant createdAt, boolean read) { }

    /** Safe to repeat and safe out of order: only news with a higher number replaces what is there. */
    public void put(Notice n) {
        jdbc.sql("""
                INSERT INTO notice (user_name, auction_id, kind, seq, price, created_at) VALUES (?, ?, ?, ?, ?, clock_timestamp())
                ON CONFLICT (user_name, auction_id, kind) DO UPDATE
                SET seq = excluded.seq, price = excluded.price, created_at = excluded.created_at, read_at = NULL WHERE notice.seq < excluded.seq""")
            .params(n.user(), n.auctionId(), n.kind().name(), n.seq(), n.price()).update();
    }

    public List<Line> of(String user, int limit) {
        return jdbc.sql("""
                SELECT n.auction_id, a.title, n.kind, n.price, n.created_at, n.read_at IS NOT NULL AS seen
                FROM notice n JOIN auction a ON a.id = n.auction_id WHERE n.user_name = ? ORDER BY n.created_at DESC LIMIT ?""")
            .params(user, limit).query((rs, i) -> new Line(rs.getLong(1), rs.getString(2), Kind.valueOf(rs.getString(3)), rs.getLong(4),
                rs.getObject(5, OffsetDateTime.class).toInstant(), rs.getBoolean(6))).list();
    }

    public int markRead(String user) {
        return jdbc.sql("UPDATE notice SET read_at = clock_timestamp() WHERE user_name = ? AND read_at IS NULL").param(user).update();
    }
}
