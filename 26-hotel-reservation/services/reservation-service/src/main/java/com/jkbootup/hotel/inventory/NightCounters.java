package com.jkbootup.hotel.inventory;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The counters of one table of nights. Every method must run inside the caller's transaction: one full night rolls back the whole stay.
 *
 * <p>Nights are always given in date order, and each strategy locks them in that order. This is what prevents deadlocks between
 * overlapping stays; the order in which one UPDATE over a date range would lock its rows is not promised by PostgreSQL.
 */
public final class NightCounters {
    /** At least one night has too few rooms left. */
    public static final class SoldOut extends RuntimeException {
        public SoldOut() { super("sold out", null, false, false); }       // expected and frequent under load: no stack trace
    }

    /** Somebody else changed a night between our read and our write; nothing is wrong, try again. */
    public static final class Moved extends RuntimeException {
        public Moved() { super("version moved", null, false, false); }
    }

    public static final String REAL = "room_nights";
    public static final String LAB = "lab_nights";

    private record Row(LocalDate night, int held, int sold, int limit, long version) {
        boolean has(int rooms) { return held + sold + rooms <= limit; }
    }

    private final JdbcTemplate db;
    private final String table;

    public NightCounters(JdbcTemplate db, String table) {
        if (!table.equals(REAL) && !table.equals(LAB)) throw new IllegalArgumentException(table);      // the name goes into SQL text
        this.db = db;
        this.table = table;
    }

    /** Takes rooms on every night or throws; the caller's rollback then gives back what was already taken. */
    public void take(Strategy strategy, long roomType, List<LocalDate> nights, int rooms) {
        switch (strategy) {
            case UNPROTECTED -> {
                for (Row r : read(roomType, nights, rooms, "")) db.update("UPDATE " + table + " SET held = ? WHERE room_type_id = ? AND night = ?", r.held + rooms, roomType, Date.valueOf(r.night));
            }
            case PESSIMISTIC -> {
                read(roomType, nights, rooms, " FOR UPDATE");
                move(roomType, nights, rooms, 0);
            }
            case OPTIMISTIC -> {
                List<Row> rows = read(roomType, nights, rooms, "");
                int[][] changed = db.batchUpdate("UPDATE " + table + " SET held = held + ?, version = version + 1 WHERE room_type_id = ? AND night = ? AND version = ?", rows, rows.size(), (ps, r) -> {
                    ps.setInt(1, rooms);
                    ps.setLong(2, roomType);
                    ps.setDate(3, Date.valueOf(r.night));
                    ps.setLong(4, r.version);
                });
                if (!all(changed)) throw new Moved();
            }
            case CONDITIONAL -> {
                int[][] changed = db.batchUpdate("UPDATE " + table + " SET held = held + ?, version = version + 1 WHERE room_type_id = ? AND night = ? AND held + sold + ? <= sell_limit", nights, nights.size(), (ps, night) -> {
                    ps.setInt(1, rooms);
                    ps.setLong(2, roomType);
                    ps.setDate(3, Date.valueOf(night));
                    ps.setInt(4, rooms);
                });
                if (!all(changed)) throw new SoldOut();
            }
        }
    }

    /** Moves rooms between the counters: (-n, +n) when a hold is paid, (-n, 0) when it ends, (0, -n) when a sale is undone. */
    public void move(long roomType, List<LocalDate> nights, int held, int sold) {
        if (nights.isEmpty()) return;
        int[][] changed = db.batchUpdate("UPDATE " + table + " SET held = held + ?, sold = sold + ?, version = version + 1 WHERE room_type_id = ? AND night = ?", nights, nights.size(), (ps, night) -> {
            ps.setInt(1, held);
            ps.setInt(2, sold);
            ps.setLong(3, roomType);
            ps.setDate(4, Date.valueOf(night));
        });
        if (!all(changed)) throw new IllegalStateException("a night of room type " + roomType + " is missing");
    }

    private List<Row> read(long roomType, List<LocalDate> nights, int rooms, String lock) {
        List<Row> rows = db.query("SELECT night, held, sold, sell_limit, version FROM " + table + " WHERE room_type_id = ? AND night >= ? AND night <= ? ORDER BY night" + lock,
                (rs, i) -> new Row(rs.getObject(1, LocalDate.class), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getLong(5)),
                roomType, Date.valueOf(nights.getFirst()), Date.valueOf(nights.getLast()));
        if (rows.size() < nights.size() || !rows.stream().allMatch(r -> r.has(rooms))) throw new SoldOut();
        return rows;
    }

    private static boolean all(int[][] counts) {
        for (int[] batch : counts) for (int c : batch) if (c != 1) return false;
        return true;
    }
}
