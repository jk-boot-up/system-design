package com.jkbootup.hotel.search;

import com.jkbootup.hotel.ApiException;
import com.jkbootup.hotel.HotelProperties;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisStringCommands.SetOption;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Free rooms and price per room type and night, for searching only. A booking never reads it.
 *
 * <p>One string per night ("{@code 7:12900}"), each with its own time to live. A hash per room type would be tidier, but filling one missing
 * night would renew the life of the whole hash, and an old value could then stay for ever.
 *
 * <p>After each committed change the nights are deleted. A reader that loaded the old value just before the commit can still write it back just
 * after the delete; the time to live limits how long that mistake lasts.
 */
@Component
public class AvailabilityCache {
    public record Key(long roomType, LocalDate night) { String redis() { return "av:" + roomType + ":" + night; } }

    public record Value(int left, long priceCents) {
        static final Value NOT_ON_SALE = new Value(0, 0);
        String text() { return left + ":" + priceCents; }
        static Value parse(String s) { int c = s.indexOf(':'); return new Value(Integer.parseInt(s.substring(0, c)), Long.parseLong(s.substring(c + 1))); }
    }

    /** @param fromCache how many of the asked nights came from Redis */
    public record Answer(Map<Key, Value> values, int fromCache) {}

    private static final Logger log = LoggerFactory.getLogger(AvailabilityCache.class);
    private static final long REST_NANOS = TimeUnit.SECONDS.toNanos(2);

    private final StringRedisTemplate redis;
    private final JdbcClient db;
    private final HotelProperties props;
    /** Without Redis, all searches would go to PostgreSQL and take its connections from the guests who are booking. This many may. */
    private final Semaphore databaseReads = new Semaphore(6);
    /** Measured with the monotonic clock: a correction of the computer's time must not switch the cache off for an hour. */
    private volatile long redisFailedAt = System.nanoTime() - REST_NANOS;

    AvailabilityCache(StringRedisTemplate redis, JdbcClient db, HotelProperties props) { this.redis = redis; this.db = db; this.props = props; }

    public Answer get(List<Long> roomTypes, List<LocalDate> nights) {
        List<Key> keys = new ArrayList<>(roomTypes.size() * nights.size());
        for (long t : roomTypes) for (LocalDate n : nights) keys.add(new Key(t, n));
        Map<Key, Value> found = new HashMap<>();
        List<String> cached = withRedis(() -> redis.opsForValue().multiGet(keys.stream().map(Key::redis).toList()));
        List<Long> missing = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            String v = cached == null ? null : cached.get(i);
            if (v != null) found.put(keys.get(i), Value.parse(v));
            else if (missing.isEmpty() || missing.getLast() != keys.get(i).roomType) missing.add(keys.get(i).roomType);
        }
        int hits = found.size();
        if (!missing.isEmpty()) {
            Map<Key, Value> loaded = load(missing, nights);
            for (long t : missing) for (LocalDate n : nights) loaded.putIfAbsent(new Key(t, n), Value.NOT_ON_SALE);
            found.putAll(loaded);
            withRedis(() -> { fill(loaded); return null; });
        }
        return new Answer(found, hits);
    }

    /** Best effort, after the commit. When Redis is away, the time to live does this job a little later. */
    public void forget(long roomType, List<LocalDate> nights) {
        withRedis(() -> redis.delete(nights.stream().map(n -> new Key(roomType, n).redis()).toList()));
    }

    private Map<Key, Value> load(List<Long> roomTypes, List<LocalDate> nights) {
        boolean mine = false;
        try {
            mine = databaseReads.tryAcquire(300, TimeUnit.MILLISECONDS);
            if (!mine) throw new ApiException(503, "SEARCH_BUSY", "search is overloaded; booking still works");
            Map<Key, Value> out = new HashMap<>();
            db.sql("SELECT room_type_id, night, GREATEST(0, sell_limit - held - sold), price_cents FROM room_nights WHERE room_type_id IN (:t) AND night >= :a AND night <= :b")
                    .param("t", roomTypes).param("a", Date.valueOf(nights.getFirst())).param("b", Date.valueOf(nights.getLast()))
                    .query(rs -> { out.put(new Key(rs.getLong(1), rs.getObject(2, LocalDate.class)), new Value(rs.getInt(3), rs.getLong(4))); });
            return out;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new ApiException(503, "SEARCH_BUSY", "interrupted"); }
        finally { if (mine) databaseReads.release(); }
    }

    private void fill(Map<Key, Value> values) {
        if (props.cacheTtl().isZero()) return;
        redis.executePipelined((RedisCallback<Object>) c -> {
            values.forEach((k, v) -> c.stringCommands().set(k.redis().getBytes(StandardCharsets.UTF_8), v.text().getBytes(StandardCharsets.UTF_8), Expiration.from(props.cacheTtl()), SetOption.UPSERT));
            return null;
        });
    }

    private interface Work<T> { T run(); }

    /** After a failure Redis is left alone for a moment; otherwise every search would first wait for the same timeout. */
    private <T> T withRedis(Work<T> work) {
        if (System.nanoTime() - redisFailedAt < REST_NANOS) return null;
        try { return work.run(); }
        catch (DataAccessException e) {
            redisFailedAt = System.nanoTime();
            log.warn("redis is not available, searching in the database: {}", e.getMostSpecificCause().getMessage());
            return null;
        }
    }
}
