package com.jkbootup.notify.delivery;

import com.jkbootup.notify.core.Channel;
import com.jkbootup.notify.delivery.Records.Delivery;
import com.jkbootup.notify.delivery.Records.Preferences;
import com.jkbootup.notify.delivery.Records.Template;
import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL of the notification service. */
@Repository
public class Store {
    private final JdbcClient db;

    public Store(JdbcClient db) {
        this.db = db;
    }

    // ---- preferences and templates
    public Preferences preferences(String userId) {
        return db.sql("SELECT * FROM preferences WHERE user_id = :u").param("u", userId).query((rs, n) -> {
            Array opted = rs.getArray("opted_out");
            return new Preferences(userId, rs.getString("email"), rs.getString("phone"), rs.getString("push_token"), rs.getBoolean("email_enabled"),
                    rs.getBoolean("sms_enabled"), rs.getBoolean("push_enabled"), rs.getObject("quiet_start", LocalTime.class), rs.getObject("quiet_end", LocalTime.class),
                    rs.getString("time_zone"), opted == null ? List.of() : Arrays.asList((String[]) opted.getArray()));
        }).optional().orElse(Preferences.defaults(userId));
    }

    public void savePreferences(Preferences p, Instant now) {
        db.sql("""
                INSERT INTO preferences (user_id, email, phone, push_token, email_enabled, sms_enabled, push_enabled, quiet_start, quiet_end, time_zone, opted_out, updated_at)
                VALUES (:u, :email, :phone, :push, :ee, :se, :pe, :qs, :qe, :tz, string_to_array(:opt, ','), :now)
                ON CONFLICT (user_id) DO UPDATE SET email = :email, phone = :phone, push_token = :push, email_enabled = :ee, sms_enabled = :se, push_enabled = :pe,
                    quiet_start = :qs, quiet_end = :qe, time_zone = :tz, opted_out = string_to_array(:opt, ','), updated_at = :now
                """).param("u", p.userId()).param("email", p.email()).param("phone", p.phone()).param("push", p.pushToken()).param("ee", p.emailEnabled())
                .param("se", p.smsEnabled()).param("pe", p.pushEnabled()).param("qs", p.quietStart()).param("qe", p.quietEnd()).param("tz", p.timeZone())
                .param("opt", String.join(",", p.optedOut())).param("now", Timestamp.from(now)).update();
    }

    public List<Template> templates(String name) {
        return db.sql("SELECT name, channel, subject, body FROM templates WHERE name = :n").param("n", name)
                .query((rs, i) -> new Template(rs.getString(1), Channel.valueOf(rs.getString(2)), rs.getString(3), rs.getString(4))).list();
    }

    // ---- notifications
    public record NotificationRow(String id, String requestHash) {}

    public Optional<NotificationRow> notificationByKey(String key) {
        return db.sql("SELECT id, request_hash FROM notifications WHERE idempotency_key = :k").param("k", key)
                .query((rs, i) -> new NotificationRow(rs.getString(1), rs.getString(2))).optional();
    }

    /** @return false if the idempotency key already exists (a concurrent request won the race) */
    public boolean insertNotification(String id, String userId, String template, String paramsJson, String priority, String key, String hash, Instant now) {
        return db.sql("""
                INSERT INTO notifications (id, user_id, template, params, priority, idempotency_key, request_hash, created_at)
                VALUES (:id::uuid, :u, :t, :p::jsonb, :pr, :k, :h, :now) ON CONFLICT (idempotency_key) DO NOTHING
                """).param("id", id).param("u", userId).param("t", template).param("p", paramsJson).param("pr", priority).param("k", key).param("h", hash)
                .param("now", Timestamp.from(now)).update() == 1;
    }

    public void insertDelivery(String id, String notificationId, String userId, Channel channel, String priority, String address, String subject, String body,
                               String status, String reason, Instant nextAttemptAt, Instant now) {
        db.sql("""
                INSERT INTO deliveries (id, notification_id, user_id, channel, priority, address, subject, body, status, reason, next_attempt_at, created_at)
                VALUES (:id::uuid, :n::uuid, :u, :c, :pr, :a, :s, :b, :st, :r, :next, :now)
                """).param("id", id).param("n", notificationId).param("u", userId).param("c", channel.name()).param("pr", priority).param("a", address)
                .param("s", subject).param("b", body).param("st", status).param("r", reason).param("next", Timestamp.from(nextAttemptAt)).param("now", Timestamp.from(now)).update();
    }

    public int recentCount(String userId, Channel channel, Instant since) {
        return db.sql("SELECT count(*) FROM deliveries WHERE user_id = :u AND channel = :c AND priority = 'NORMAL' AND status <> 'SUPPRESSED' AND created_at > :since")
                .param("u", userId).param("c", channel.name()).param("since", Timestamp.from(since)).query(Integer.class).single();
    }

    private static Delivery delivery(java.sql.ResultSet rs) throws SQLException {
        Timestamp sent = rs.getTimestamp("sent_at");
        return new Delivery(rs.getString("id"), rs.getString("notification_id"), rs.getString("user_id"), Channel.valueOf(rs.getString("channel")), rs.getString("priority"),
                rs.getString("address"), rs.getString("subject"), rs.getString("body"), rs.getString("status"), rs.getString("reason"), rs.getInt("attempts"),
                rs.getTimestamp("next_attempt_at").toInstant(), rs.getString("provider"), rs.getString("provider_message_id"), sent == null ? null : sent.toInstant());
    }

    public List<Delivery> deliveriesOf(String notificationId) {
        return db.sql("SELECT * FROM deliveries WHERE notification_id = :n::uuid ORDER BY channel").param("n", notificationId).query((rs, i) -> delivery(rs)).list();
    }

    public Optional<String> userOf(String notificationId) {
        return db.sql("SELECT user_id FROM notifications WHERE id = :n::uuid").param("n", notificationId).query(String.class).optional();
    }

    public List<Delivery> byStatus(String status, int limit) {
        return db.sql("SELECT * FROM deliveries WHERE status = :s ORDER BY created_at DESC LIMIT :l").param("s", status).param("l", limit).query((rs, i) -> delivery(rs)).list();
    }

    // ---- dispatching
    /**
     * Claims up to {@code limit} due deliveries for this worker: PENDING rows whose time has come, and SENDING rows whose lease expired
     * (their worker died). SKIP LOCKED lets any number of dispatchers poll concurrently without waiting on each other or sending twice.
     */
    public List<Delivery> claim(Instant now, Instant leaseUntil, int limit) {
        return db.sql("""
                UPDATE deliveries SET status = 'SENDING', attempts = attempts + 1, locked_until = :lease
                WHERE id IN (SELECT id FROM deliveries
                             WHERE (status = 'PENDING' AND next_attempt_at <= :now) OR (status = 'SENDING' AND locked_until < :now)
                             ORDER BY (priority = 'CRITICAL') DESC, next_attempt_at
                             LIMIT :limit FOR UPDATE SKIP LOCKED)
                RETURNING *
                """).param("lease", Timestamp.from(leaseUntil)).param("now", Timestamp.from(now)).param("limit", limit).query((rs, i) -> delivery(rs)).list();
    }

    public void markSent(String id, String provider, String providerMessageId, Instant now) {
        db.sql("UPDATE deliveries SET status = 'SENT', provider = :p, provider_message_id = :m, sent_at = :now, locked_until = NULL, reason = NULL WHERE id = :id::uuid AND status = 'SENDING'")
                .param("p", provider).param("m", providerMessageId).param("now", Timestamp.from(now)).param("id", id).update();
    }

    public void reschedule(String id, Instant at, String reason) {
        db.sql("UPDATE deliveries SET status = 'PENDING', next_attempt_at = :at, reason = :r, locked_until = NULL WHERE id = :id::uuid AND status = 'SENDING'")
                .param("at", Timestamp.from(at)).param("r", reason).param("id", id).update();
    }

    public void finish(String id, String status, String reason) {
        db.sql("UPDATE deliveries SET status = :s, reason = :r, locked_until = NULL WHERE id = :id::uuid AND status = 'SENDING'").param("s", status).param("r", reason).param("id", id).update();
    }

    /** Operator action: put a DEAD or FAILED delivery back in the queue with a fresh attempt budget. */
    public boolean requeue(String id, Instant now) {
        return db.sql("UPDATE deliveries SET status = 'PENDING', attempts = 0, next_attempt_at = :now, reason = NULL WHERE id = :id::uuid AND status IN ('DEAD','FAILED')")
                .param("now", Timestamp.from(now)).param("id", id).update() == 1;
    }
}
