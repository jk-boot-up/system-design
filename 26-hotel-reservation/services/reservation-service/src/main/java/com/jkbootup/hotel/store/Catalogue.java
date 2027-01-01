package com.jkbootup.hotel.store;

import com.jkbootup.hotel.ApiException;
import com.jkbootup.hotel.core.HotelTime;
import com.jkbootup.hotel.core.Overbooking;
import java.sql.Date;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Hotels, room types and the nights on sale. Descriptions change rarely, so each node keeps them for a minute; counters are never kept here. */
@Repository
public class Catalogue {
    public record Hotel(long id, String name, String city, String zone, String currency, LocalTime checkInTime) {
        public HotelTime time() { return new HotelTime(ZoneId.of(zone), checkInTime); }
    }

    public record RoomType(long id, long hotelId, String name, int sleeps, int rooms, int overbookPct, long basePriceCents, int weekendPct) {}

    public record Offer(Hotel hotel, RoomType roomType) {}

    public record Night(LocalDate night, int total, int sellLimit, int held, int sold, long priceCents) {
        public int left() { return Math.max(0, sellLimit - held - sold); }
    }

    private record Kept<T>(T value, Instant until) {}

    private static final Duration KEEP = Duration.ofMinutes(1);
    private static final String OFFERS = """
            SELECT h.id h_id, h.name h_name, h.city, h.zone, h.currency, h.check_in_time, t.id, t.name, t.sleeps, t.rooms, t.overbook_pct, t.base_price_cents, t.weekend_pct
            FROM room_types t JOIN hotels h ON h.id = t.hotel_id WHERE\s""";     // \s: a text block drops spaces at the end of a line

    private final JdbcClient db;
    private final Clock clock;
    private final Map<Long, Kept<Offer>> byType = new ConcurrentHashMap<>();
    private final Map<String, Kept<List<Offer>>> byCity = new ConcurrentHashMap<>();

    Catalogue(JdbcClient db, Clock clock) { this.db = db; this.clock = clock; }

    public Offer offer(long roomType) {
        Kept<Offer> k = byType.get(roomType);
        if (k != null && k.until.isAfter(clock.instant())) return k.value;
        Offer o = offers("t.id = :v", roomType).stream().findFirst().orElseThrow(() -> new ApiException(404, "ROOM_TYPE_NOT_FOUND", "there is no room type " + roomType));
        byType.put(roomType, new Kept<>(o, clock.instant().plus(KEEP)));
        return o;
    }

    public List<Offer> inCity(String city) {
        Kept<List<Offer>> k = byCity.get(city);
        if (k != null && k.until.isAfter(clock.instant())) return k.value;
        List<Offer> o = offers("h.city = :v", city);
        if (!o.isEmpty()) byCity.put(city, new Kept<>(o, clock.instant().plus(KEEP)));      // unknown cities are not kept: anybody can invent them
        return o;
    }

    public List<Offer> ofHotel(long hotel) { return offers("h.id = :v", hotel); }

    private List<Offer> offers(String where, Object value) {
        return db.sql(OFFERS + where + " ORDER BY h.id, t.id").param("v", value).query((rs, i) -> new Offer(
                new Hotel(rs.getLong("h_id"), rs.getString("h_name"), rs.getString("city"), rs.getString("zone"), rs.getString("currency"), rs.getObject("check_in_time", LocalTime.class)),
                new RoomType(rs.getLong("id"), rs.getLong("h_id"), rs.getString("name"), rs.getInt("sleeps"), rs.getInt("rooms"), rs.getInt("overbook_pct"), rs.getLong("base_price_cents"), rs.getInt("weekend_pct")))).list();
    }

    public List<Night> nights(long roomType, LocalDate from, LocalDate to) {
        return db.sql("SELECT night, total, sell_limit, held, sold, price_cents FROM room_nights WHERE room_type_id = :t AND night >= :a AND night < :b ORDER BY night")
                .param("t", roomType).param("a", Date.valueOf(from)).param("b", Date.valueOf(to))
                .query((rs, i) -> new Night(rs.getObject(1, LocalDate.class), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getLong(6))).list();
    }

    /** A hotel that may not have a room type yet. */
    public Hotel hotel(long id) {
        return db.sql("SELECT id, name, city, zone, currency, check_in_time FROM hotels WHERE id = :id").param("id", id)
                .query((rs, i) -> new Hotel(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6, LocalTime.class))).optional()
                .orElseThrow(() -> new ApiException(404, "HOTEL_NOT_FOUND", "there is no hotel " + id));
    }

    @Transactional
    public Hotel createHotel(String name, String city, ZoneId zone, String currency) {
        long id = db.sql("INSERT INTO hotels (name, city, zone, currency) VALUES (:n, :c, :z, :m) ON CONFLICT (name) DO NOTHING RETURNING id")
                .param("n", name).param("c", city).param("z", zone.getId()).param("m", currency).query(Long.class).optional()
                .orElseThrow(() -> new ApiException(409, "HOTEL_EXISTS", "there is a hotel with this name"));
        return new Hotel(id, name, city, zone.getId(), currency, LocalTime.of(15, 0));
    }

    @Transactional
    public RoomType createRoomType(Hotel hotel, String name, int sleeps, int rooms, int overbookPct, long basePriceCents, int weekendPct, int horizonDays) {
        long id = db.sql("INSERT INTO room_types (hotel_id, name, sleeps, rooms, overbook_pct, base_price_cents, weekend_pct) VALUES (:h, :n, :s, :r, :o, :p, :w) ON CONFLICT DO NOTHING RETURNING id")
                .param("h", hotel.id()).param("n", name).param("s", sleeps).param("r", rooms).param("o", overbookPct).param("p", basePriceCents).param("w", weekendPct)
                .query(Long.class).optional().orElseThrow(() -> new ApiException(409, "ROOM_TYPE_EXISTS", "the hotel has a room type with this name"));
        // lpad also cuts: with a fixed width of 3, room 1000 would become a second room 100.
        db.sql("INSERT INTO rooms (room_type_id, number) SELECT :t, :t || '-' || lpad(n::text, GREATEST(3, length(n::text)), '0') FROM generate_series(1, :r) n").param("t", id).param("r", rooms).update();
        RoomType t = new RoomType(id, hotel.id(), name, sleeps, rooms, overbookPct, basePriceCents, weekendPct);
        openNights(hotel, t, horizonDays);
        byCity.remove(hotel.city());
        return t;
    }

    /** Puts nights on sale up to the horizon. Nights that exist are left alone, so this can run every day on every node. */
    public int openNights(Hotel hotel, RoomType t, int horizonDays) {
        LocalDate today = hotel.time().businessDate(clock.instant());
        return db.sql("""
                INSERT INTO room_nights (room_type_id, night, total, sell_limit, price_cents)
                SELECT :t, d::date, :r, :l, CASE WHEN extract(isodow FROM d) IN (5, 6) THEN :p * (100 + :w) / 100 ELSE :p END
                FROM generate_series(CAST(:a AS timestamp), CAST(:b AS timestamp), interval '1 day') d ON CONFLICT DO NOTHING""")
                .param("t", t.id()).param("r", t.rooms()).param("l", Overbooking.sellLimit(t.rooms(), t.overbookPct())).param("p", t.basePriceCents()).param("w", t.weekendPct())
                .param("a", Date.valueOf(today)).param("b", Date.valueOf(today.plusDays(horizonDays - 1L))).update();
    }

    public List<Offer> all() { return offers("h.id > :v", 0L); }

    /** Changes rooms, overbooking or price of a range of nights; refused when more is already sold than the new limit. */
    @Transactional
    public int changeNights(long roomType, LocalDate from, LocalDate to, int total, int overbookPct, Long priceCents) {
        db.sql("SELECT night FROM room_nights WHERE room_type_id = :t AND night >= :a AND night < :b ORDER BY night FOR UPDATE").param("t", roomType).param("a", Date.valueOf(from)).param("b", Date.valueOf(to))
                .query((rs, i) -> 0).list();        // the same lock order as a booking
        return db.sql("UPDATE room_nights SET total = :n, sell_limit = :l, price_cents = COALESCE(CAST(:p AS bigint), price_cents), version = version + 1 WHERE room_type_id = :t AND night >= :a AND night < :b")
                .param("n", total).param("l", Overbooking.sellLimit(total, overbookPct)).param("p", priceCents).param("t", roomType).param("a", Date.valueOf(from)).param("b", Date.valueOf(to)).update();
    }
}
