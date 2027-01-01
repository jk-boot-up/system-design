package com.jkbootup.auction.store;

import com.jkbootup.auction.core.Auction;
import com.jkbootup.auction.core.AuctionView;
import com.jkbootup.auction.core.BidResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL on auctions and bids. Methods named lock… must run inside a transaction. */
@Repository
public class AuctionStore {
    private static final String COLUMNS = "id, seller, title, start_price, reserve_price, starts_at, ends_at, status, price, leader, "
            + "leader_max, bid_count, seq, extensions, last_event_at";

    private final JdbcClient jdbc;
    private final JdbcTemplate template;

    public AuctionStore(JdbcClient jdbc, JdbcTemplate template) {
        this.jdbc = jdbc;
        this.template = template;
    }

    /** One accepted bid as it is stored. {@code max} is secret; the API never shows it to anyone but its bidder. */
    public record StoredBid(long auctionId, String bidder, long max, String key, BidResult result, Instant placedAt) { }

    /** @return the new auction, or the one that this seller created earlier with the same key */
    public Auction create(String seller, String title, long startPrice, Long reserve, Instant startsAt, Instant endsAt, String key) {
        jdbc.sql("""
                INSERT INTO auction (seller, title, start_price, reserve_price, starts_at, first_ends_at, ends_at, status, price, last_event_at, create_key)
                VALUES (:seller, :title, :start, CAST(:reserve AS bigint), :startsAt, :endsAt, :endsAt, 'OPEN', :start, :startsAt, :key)
                ON CONFLICT (seller, create_key) DO NOTHING""")
            .param("seller", seller).param("title", title).param("start", startPrice).param("reserve", reserve)
            .param("startsAt", at(startsAt)).param("endsAt", at(endsAt)).param("key", key).update();
        return jdbc.sql("SELECT " + COLUMNS + " FROM auction WHERE seller = ? AND create_key = ?").params(seller, key)
            .query(AuctionStore::auction).single();
    }

    public Optional<Auction> find(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM auction WHERE id = ?").param(id).query(AuctionStore::auction).optional();
    }

    /** Takes the lock that puts all changes of this auction in one order, on every node. */
    public Optional<Auction> lock(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM auction WHERE id = ? FOR UPDATE").param(id).query(AuctionStore::auction).optional();
    }

    /**
     * Auctions whose time is over and that nobody is working on. SKIP LOCKED lets several nodes share the work. PostgreSQL checks
     * the condition again on the newest version of a row before it locks it, so an auction extended a moment ago is left out.
     */
    public List<Auction> lockDue(Instant now, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM auction WHERE status = 'OPEN' AND ends_at <= ? ORDER BY ends_at LIMIT ? FOR UPDATE SKIP LOCKED")
            .params(at(now), limit).query(AuctionStore::auction).list();
    }

    public List<Auction> open(int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM auction WHERE status = 'OPEN' ORDER BY ends_at LIMIT ?").param(limit)
            .query(AuctionStore::auction).list();
    }

    public List<AuctionView> views(Collection<Long> ids) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM auction WHERE id = ANY(?)").param(ids.toArray(Long[]::new))
            .query(AuctionStore::auction).list().stream().map(AuctionView::of).toList();
    }

    /** Writes the state that the rules produced. The caller holds the row lock, so no version check is needed. */
    public void save(Auction a) {
        jdbc.sql("""
                UPDATE auction SET ends_at = ?, status = ?, price = ?, leader = ?, leader_max = ?, bid_count = ?, seq = ?, extensions = ?, last_event_at = ?
                WHERE id = ?""")
            .params(at(a.endsAt()), a.status().name(), a.price(), a.leader(), a.leaderMax(), a.bidCount(), a.seq(), a.extensions(), at(a.lastEventAt()), a.id())
            .update();
    }

    public void insertBids(List<StoredBid> bids) {
        template.batchUpdate("""
                INSERT INTO bid (auction_id, seq, bidder, max_amount, outcome, price_after, minimum_after, ends_at_after, placed_at, idem_key)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", bids, bids.size(), (ps, b) -> {
            BidResult r = b.result();
            ps.setLong(1, b.auctionId()); ps.setLong(2, r.seq()); ps.setString(3, b.bidder()); ps.setLong(4, b.max());
            ps.setString(5, r.outcome().name()); ps.setLong(6, r.price()); ps.setLong(7, r.minimumBid());
            ps.setObject(8, at(r.endsAt())); ps.setObject(9, at(b.placedAt())); ps.setString(10, b.key());
        });
    }

    public List<StoredBid> bidsByKey(long auctionId, Collection<String> keys) {
        return jdbc.sql("SELECT * FROM bid WHERE auction_id = ? AND idem_key = ANY(?)").params(auctionId, keys.toArray(String[]::new))
            .query(AuctionStore::bid).list();
    }

    /** Newest first; {@code beforeSeq} is the cursor. */
    public List<StoredBid> history(long auctionId, long beforeSeq, int limit) {
        return jdbc.sql("SELECT * FROM bid WHERE auction_id = ? AND seq < ? ORDER BY seq DESC LIMIT ?").params(auctionId, beforeSeq, limit)
            .query(AuctionStore::bid).list();
    }

    static OffsetDateTime at(Instant i) { return i.atOffset(ZoneOffset.UTC); }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static Auction auction(ResultSet rs, int row) throws SQLException {
        long reserve = rs.getLong("reserve_price");
        Long reserveOrNone = rs.wasNull() ? null : reserve;
        return new Auction(rs.getLong("id"), rs.getString("seller"), rs.getString("title"), rs.getLong("start_price"), reserveOrNone,
            instant(rs, "starts_at"), instant(rs, "ends_at"), Auction.Status.valueOf(rs.getString("status")), rs.getLong("price"),
            rs.getString("leader"), rs.getLong("leader_max"), rs.getInt("bid_count"), rs.getLong("seq"), rs.getInt("extensions"),
            instant(rs, "last_event_at"));
    }

    private static StoredBid bid(ResultSet rs, int row) throws SQLException {
        var result = new BidResult(BidResult.Outcome.valueOf(rs.getString("outcome")), rs.getLong("seq"), rs.getLong("price_after"),
            rs.getLong("minimum_after"), instant(rs, "ends_at_after"), true);
        return new StoredBid(rs.getLong("auction_id"), rs.getString("bidder"), rs.getLong("max_amount"), rs.getString("idem_key"), result,
            instant(rs, "placed_at"));
    }
}
