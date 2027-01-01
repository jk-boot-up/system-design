package com.jkbootup.hotel.events;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves events from the outbox to a Redis stream. If the process dies after sending and before the commit, the events go out again:
 * at least once, which is why every event carries an id that readers can recognise.
 */
@Component
public class EventRelay {
    public static final String STREAM = "hotel.events";
    private record Waiting(long id, String eventId, String type, String payload) {}

    private final JdbcClient db;
    private final StringRedisTemplate redis;
    private final Clock clock;

    EventRelay(JdbcClient db, StringRedisTemplate redis, Clock clock) { this.db = db; this.redis = redis; this.clock = clock; }

    @Transactional
    public int relay(int max) {
        // One relay at a time in the whole system, otherwise two nodes could send the events of one reservation in the wrong order.
        if (!db.sql("SELECT pg_try_advisory_xact_lock(26001)").query(Boolean.class).single()) return 0;
        List<Waiting> events = db.sql("SELECT id, event_id::text, type, payload FROM outbox WHERE published_at IS NULL ORDER BY id LIMIT :m").param("m", max)
                .query((rs, i) -> new Waiting(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4))).list();
        for (Waiting e : events) {
            redis.opsForStream().add(StreamRecords.mapBacked(Map.of("eventId", e.eventId, "type", e.type, "payload", e.payload)).withStreamKey(STREAM), XAddOptions.maxlen(100_000).approximateTrimming(true));
            db.sql("UPDATE outbox SET published_at = :n WHERE id = :id").param("n", Timestamp.from(clock.instant())).param("id", e.id).update();
        }
        return events.size();
    }
}
