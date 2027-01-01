package com.jkbootup.hotel.events;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A reader of the event stream: one message to the guest per event, written to a table instead of being mailed. */
@Component
public class GuestMailer {
    private static final String GROUP = "mailer";
    private final StringRedisTemplate redis;
    private final JdbcClient db;
    private final JsonMapper json;
    private final Clock clock;
    private final String me = "mailer-" + UUID.randomUUID();
    private volatile boolean groupReady;

    GuestMailer(StringRedisTemplate redis, JdbcClient db, JsonMapper json, Clock clock) { this.redis = redis; this.db = db; this.json = json; this.clock = clock; }

    /** @param idle events that another reader took this long ago and never finished are taken over: that reader is dead */
    public int poll(int max, Duration idle) {
        ensureGroup();
        int n = 0;
        RecordId[] left = redis.opsForStream().pending(EventRelay.STREAM, GROUP, Range.unbounded(), max).stream()
                .filter(p -> p.getElapsedTimeSinceLastDelivery().compareTo(idle) >= 0).map(PendingMessage::getId).toArray(RecordId[]::new);
        if (left.length > 0) n += handle(redis.<Object, Object>opsForStream().claim(EventRelay.STREAM, GROUP, me, idle, left));
        return n + handle(redis.<Object, Object>opsForStream().read(Consumer.from(GROUP, me), StreamReadOptions.empty().count(max), StreamOffset.create(EventRelay.STREAM, ReadOffset.lastConsumed())));
    }

    private int handle(List<MapRecord<String, Object, Object>> records) {
        if (records == null) return 0;
        int fresh = 0;
        for (var r : records) {
            JsonNode p = json.readTree(r.getValue().get("payload").toString());
            String subject = switch (r.getValue().get("type").toString()) {
                case "ReservationConfirmed" -> "Your stay from " + p.path("checkIn").asString("") + " is confirmed";
                case "ReservationCancelled" -> "Your stay from " + p.path("checkIn").asString("") + " is cancelled";
                case "GuestWalked" -> "We are sorry: we have booked you into a partner hotel";
                case "GuestDidNotArrive" -> "We missed you on " + p.path("checkIn").asString("");
                default -> null;            // a newer event type; older readers skip it
            };
            // First the lasting effect, then the acknowledgement. The event id as primary key turns "twice" into "once".
            if (subject != null) fresh += db.sql("INSERT INTO guest_messages VALUES (CAST(:e AS uuid), :g, :s, :n) ON CONFLICT DO NOTHING").param("e", r.getValue().get("eventId").toString()).param("g", p.path("guest").asString(""))
                    .param("s", subject).param("n", Timestamp.from(clock.instant())).update();
            redis.opsForStream().acknowledge(EventRelay.STREAM, GROUP, r.getId());
        }
        return fresh;
    }

    private void ensureGroup() {
        if (groupReady && Boolean.TRUE.equals(redis.hasKey(EventRelay.STREAM))) return;      // Redis may have come back empty
        try { redis.opsForStream().createGroup(EventRelay.STREAM, ReadOffset.from("0"), GROUP); }
        catch (RedisSystemException e) { if (e.getCause() == null || !String.valueOf(e.getCause().getMessage()).contains("BUSYGROUP")) throw e; }
        groupReady = true;
    }
}
