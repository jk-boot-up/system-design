package com.jkbootup.exchange.gateway.store;

import com.jkbootup.exchange.gateway.core.Candle;
import com.jkbootup.exchange.gateway.core.PublicBook;
import com.jkbootup.exchange.gateway.wire.Wire;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The feed as tables. The position in the feed is a row that changes in the same transaction as the data, so every event counts exactly once, whatever
 * crashes, and however many gateways do this at the same time: the row lock lets them take turns, and whoever comes second finds the work done.
 */
@Repository
public class Projection {
    public record OrderRow(long id, int account, int clientOrderId, int symbol, boolean buy, int price, int quantity, int open, int filled, long filledValue, String status, String reason,
                           Timestamp createdAt, Timestamp updatedAt) {}
    public record TradeRow(long event, int symbol, int price, int quantity, boolean buy, Timestamp at) {}

    private static final RowMapper<OrderRow> ORDER = (r, i) -> new OrderRow(r.getLong("id"), r.getInt("account"), r.getInt("client_order_id"), r.getInt("symbol"), r.getInt("side") == 1,
            r.getInt("price"), r.getInt("quantity"), r.getInt("open"), r.getInt("filled"), r.getLong("filled_value"), r.getString("status"), r.getString("reason"),
            r.getTimestamp("created_at"), r.getTimestamp("updated_at"));

    private final JdbcTemplate db;
    private final TransactionTemplate tx, oneMoment;

    public Projection(JdbcTemplate db, PlatformTransactionManager tm) {
        this.db = db;
        tx = new TransactionTemplate(tm);
        oneMoment = new TransactionTemplate(tm);
        oneMoment.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        oneMoment.setReadOnly(true);
    }

    public long position() {
        return db.queryForObject("SELECT next_event FROM feed_position", Long.class);
    }

    /** @return the first event that is not yet in the books */
    public long loadBooks(List<PublicBook> books) {
        return oneMoment.execute(s -> {
            long next = position();
            db.query("SELECT symbol, side, price, quantity, orders FROM book_levels",
                    r -> { books.get(r.getInt(1)).level(next - 1, r.getInt(2) == 1, r.getInt(3), r.getInt(4), r.getInt(5)); });
            db.query("SELECT symbol, last_price, halted FROM market_state", r -> {
                books.get(r.getInt(1)).traded(next - 1, r.getInt(2));
                books.get(r.getInt(1)).halted(r.getBoolean(3));
            });
            return next;
        });
    }

    /**
     * @param events in order, without a gap
     * @return the next event that is wanted
     */
    public long apply(List<Wire.Event> events) {
        return tx.execute(s -> {
            db.execute("SET LOCAL synchronous_commit = off");           // if the database loses its last moment, rows and position go back together and we read again
            long next = db.queryForObject("SELECT next_event FROM feed_position FOR UPDATE", Long.class);
            if (events.isEmpty() || events.getLast().seq() < next) return next;
            if (events.getFirst().seq() > next) return next;            // a gap: read again from there
            Batch b = new Batch();
            for (Wire.Event e : events) if (e.seq() >= next) b.add(e);
            write(b);
            long after = events.getLast().seq() + 1;
            db.update("UPDATE feed_position SET next_event = ?", after);
            return after;
        });
    }

    private void write(Batch b) {
        db.batchUpdate("""
                INSERT INTO orders (id, account, client_order_id, symbol, side, price, quantity, open, filled, filled_value, status, reason, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                b.orders.entrySet().stream().filter(x -> x.getValue().accepted != null).map(x -> {
                    var o = x.getValue();
                    var a = o.accepted;
                    return new Object[]{x.getKey(), a.account(), a.clientOrderId(), a.symbol(), a.buy() ? 1 : 2, o.price != null ? o.price : a.price(), o.filled + o.open + canceled(o, a),
                            o.open, o.filled, o.filledValue, o.status == null ? "OPEN" : o.status, o.reason, time(a.ts()), time(o.ts)};
                }).toList());
        db.batchUpdate("""
                UPDATE orders SET price = coalesce(?, price), open = ?, filled = filled + ?, filled_value = filled_value + ?,
                  quantity = CASE WHEN ? THEN filled + ? + ? ELSE quantity END, status = coalesce(?, status), reason = coalesce(?, reason), updated_at = ? WHERE id = ?""",
                b.orders.entrySet().stream().filter(x -> x.getValue().accepted == null).map(x -> {
                    var o = x.getValue();
                    return new Object[]{o.price, o.open, o.filled, o.filledValue, o.price != null && o.open > 0, o.filled, o.open, o.status, o.reason, time(o.ts), x.getKey()};
                }).toList());
        db.batchUpdate("INSERT INTO trades (event_seq, symbol, price, quantity, taker_side, taker_order, maker_order, taker, maker, at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                b.trades.stream().map(e -> new Object[]{e.seq(), e.symbol(), e.price(), e.quantity(), e.buy() ? 1 : 2, e.orderId(), e.otherOrderId(), e.account(), e.otherAccount(), time(e.ts())}).toList());
        db.batchUpdate("""
                INSERT INTO candles AS c (symbol, minute, open, high, low, close, volume, trades) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (symbol, minute) DO UPDATE SET high = greatest(c.high, excluded.high), low = least(c.low, excluded.low), close = excluded.close,
                  volume = c.volume + excluded.volume, trades = c.trades + excluded.trades""",
                b.candles.entrySet().stream().map(x -> {
                    Candle c = x.getValue();
                    return new Object[]{x.getKey().symbol(), new Timestamp(c.startSecond() * 1000), c.open(), c.high(), c.low(), c.close(), c.volume(), c.trades()};
                }).toList());
        db.batchUpdate("DELETE FROM book_levels WHERE symbol = ? AND side = ? AND price = ?",
                b.levels.values().stream().filter(e -> e.quantity() == 0).map(e -> new Object[]{e.symbol(), e.buy() ? 1 : 2, e.price()}).toList());
        db.batchUpdate("""
                INSERT INTO book_levels (symbol, side, price, quantity, orders) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (symbol, side, price) DO UPDATE SET quantity = excluded.quantity, orders = excluded.orders""",
                b.levels.values().stream().filter(e -> e.quantity() > 0).map(e -> new Object[]{e.symbol(), e.buy() ? 1 : 2, e.price(), e.quantity(), e.remaining()}).toList());
        db.batchUpdate("INSERT INTO balances AS b (account, symbol, amount) VALUES (?, ?, ?) ON CONFLICT (account, symbol) DO UPDATE SET amount = b.amount + excluded.amount",
                b.balances.entrySet().stream().map(x -> new Object[]{x.getKey().account(), x.getKey().symbol(), x.getValue()}).toList());
        db.batchUpdate("INSERT INTO market_state (symbol, last_price, halted) VALUES (?, ?, false) ON CONFLICT (symbol) DO UPDATE SET last_price = excluded.last_price",
                b.lastPrices.entrySet().stream().map(x -> new Object[]{x.getKey(), x.getValue()}).toList());
        db.batchUpdate("INSERT INTO market_state (symbol, last_price, halted) VALUES (?, ?, ?) ON CONFLICT (symbol) DO UPDATE SET halted = excluded.halted",
                b.halts.entrySet().stream().map(x -> new Object[]{x.getKey(), com.jkbootup.exchange.gateway.core.Instruments.ALL.get(x.getKey()).listingPrice(), x.getValue()}).toList());
    }

    /** What was cancelled still belongs to the quantity that was asked for. */
    private static int canceled(Batch.OrderChange o, Wire.Event accepted) {
        return "CANCELED".equals(o.status) && o.price == null ? accepted.quantity() - o.filled : 0;
    }

    private static Timestamp time(long nanos) {
        Timestamp t = new Timestamp(nanos / 1_000_000);
        t.setNanos((int) (nanos % 1_000_000_000));
        return t;
    }

    // ---------------------------------------------------------------- questions

    /** @return null when the account has no such order; whether somebody else has it is not told */
    public OrderRow order(int account, long id) {
        return db.query("SELECT * FROM orders WHERE id = ? AND account = ?", ORDER, id, account).stream().findFirst().orElse(null);
    }

    public List<OrderRow> orders(int account, boolean openOnly, long before, int limit) {
        return db.query("SELECT * FROM orders WHERE account = ? AND id < ? " + (openOnly ? "AND status = 'OPEN' " : "") + "ORDER BY id DESC LIMIT ?", ORDER, account, before, limit);
    }

    /** By symbol number; −1 is money. */
    public Map<Integer, Long> balances(int account) {
        Map<Integer, Long> m = new TreeMap<>();
        db.query("SELECT symbol, amount FROM balances WHERE account = ?", r -> { m.put(r.getInt(1), r.getLong(2)); }, account);
        return m;
    }

    public long reservedCash(int account) {
        return db.queryForObject("SELECT coalesce(sum(price::bigint * open), 0) FROM orders WHERE account = ? AND status = 'OPEN' AND side = 1", Long.class, account);
    }

    public List<TradeRow> trades(int symbol, long before, int limit) {
        return db.query("SELECT event_seq, symbol, price, quantity, taker_side, at FROM trades WHERE symbol = ? AND event_seq < ? ORDER BY event_seq DESC LIMIT ?",
                (r, i) -> new TradeRow(r.getLong(1), r.getInt(2), r.getInt(3), r.getInt(4), r.getInt(5) == 1, r.getTimestamp(6)), symbol, before, limit);
    }

    /** The newest minutes, in order of time. */
    public List<Candle> minutes(int symbol, int count) {
        return db.query("""
                SELECT * FROM (SELECT * FROM candles WHERE symbol = ? ORDER BY minute DESC LIMIT ?) c ORDER BY minute""",
                (r, i) -> new Candle(r.getTimestamp("minute").getTime() / 1000, r.getInt("open"), r.getInt("high"), r.getInt("low"), r.getInt("close"), r.getLong("volume"), r.getInt("trades")),
                symbol, count);
    }
}
