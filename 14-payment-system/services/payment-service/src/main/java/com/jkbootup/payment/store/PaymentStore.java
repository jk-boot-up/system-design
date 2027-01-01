package com.jkbootup.payment.store;

import static com.jkbootup.payment.store.Sql.at;
import static com.jkbootup.payment.store.Sql.instant;
import static com.jkbootup.payment.store.Sql.uuid;

import com.jkbootup.payment.core.OperationType;
import com.jkbootup.payment.core.PaymentState;
import com.jkbootup.payment.core.PaymentStatus;
import com.jkbootup.payment.core.Reconciler.OurStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL for merchants, payments and operations. The rule for writers: lock the payment row, then read what the decision depends on, then write.
 * Every writer takes that one lock before anything else, so two writers of a payment wait for each other and cannot deadlock.
 */
@Repository
public class PaymentStore {
    public record Merchant(UUID id, String name, int feeBps, long feeFixed) {}
    public record Payment(UUID id, UUID merchantId, String orderRef, String currency, String cardToken, boolean autoCapture, PaymentState state,
                          String chargeRef, String declineCode, Instant createdAt, Instant updatedAt) {}
    public record Operation(UUID id, UUID paymentId, UUID merchantId, OperationType type, long amount, String currency, OurStatus status, byte[] requestHash,
                            String providerRef, String failureCode, int attempts, Instant nextAttemptAt, Instant createdAt, String resolvedBy) {
        public boolean pending() { return status == OurStatus.PENDING; }
    }

    private final JdbcClient db;

    public PaymentStore(JdbcClient db) { this.db = db; }

    // ---- merchants
    public void createMerchant(Merchant m, byte[] keyHash, Instant now) {
        db.sql("INSERT INTO merchant (id, name, api_key_hash, fee_bps, fee_fixed_minor, created_at) VALUES (?, ?, ?, ?, ?, ?)")
                .params(m.id(), m.name(), keyHash, m.feeBps(), m.feeFixed(), at(now)).update();
    }

    public Optional<Merchant> merchantByKey(byte[] keyHash) { return db.sql("SELECT * FROM merchant WHERE api_key_hash = ?").param(keyHash).query(PaymentStore::merchant).optional(); }
    public Merchant merchant(UUID id) { return db.sql("SELECT * FROM merchant WHERE id = ?").param(id).query(PaymentStore::merchant).single(); }

    // ---- payments
    public void insert(Payment p) {
        db.sql("""
                INSERT INTO payment (id, merchant_id, order_ref, currency, amount_minor, card_token, auto_capture, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(p.id(), p.merchantId(), p.orderRef(), p.currency(), p.state().amount(), p.cardToken(), p.autoCapture(), p.state().status().name(), at(p.createdAt()), at(p.createdAt()))
                .update();
    }

    public Optional<Payment> find(UUID merchant, UUID id) {
        return db.sql("SELECT * FROM payment WHERE id = ? AND merchant_id = ?").params(id, merchant).query(PaymentStore::payment).optional();
    }

    /** The lock every writer takes first. NO KEY: other tables may still point at the row meanwhile. */
    public Optional<Payment> lock(UUID id) { return db.sql("SELECT * FROM payment WHERE id = ? FOR NO KEY UPDATE").param(id).query(PaymentStore::payment).optional(); }

    public List<Payment> latest(UUID merchant, UUID before, int limit) {
        return db.sql("SELECT * FROM payment WHERE merchant_id = :m AND (:b::uuid IS NULL OR id < :b::uuid) ORDER BY id DESC LIMIT :n")
                .param("m", merchant).param("b", before, Types.OTHER).param("n", limit).query(PaymentStore::payment).list();
    }

    public void save(UUID id, PaymentState s, String chargeRef, String declineCode, Instant now) {
        db.sql("""
                UPDATE payment SET status = ?, captured_minor = ?, refunded_minor = ?, refund_pending_minor = ?, provider_charge_ref = coalesce(?::text, provider_charge_ref),
                       decline_code = coalesce(?::text, decline_code), updated_at = ? WHERE id = ?""")
                .params(s.status().name(), s.captured(), s.refunded(), s.refundPending(), chargeRef, declineCode, at(now), id).update();
    }

    // ---- operations
    /** False when the merchant has used this key before. A second insert with the same key waits here until the one before it commits or fails. */
    public boolean insert(Operation o, String key, Instant nextAttemptAt) {
        return db.sql("""
                INSERT INTO operation (id, payment_id, merchant_id, type, amount_minor, currency, idempotency_key, request_hash, next_attempt_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (merchant_id, idempotency_key) DO NOTHING""")
                .params(o.id(), o.paymentId(), o.merchantId(), o.type().name(), o.amount(), o.currency(), key, o.requestHash(), at(nextAttemptAt), at(o.createdAt())).update() == 1;
    }

    public Optional<Operation> byKey(UUID merchant, String key) {
        return db.sql("SELECT * FROM operation WHERE merchant_id = ? AND idempotency_key = ?").params(merchant, key).query(PaymentStore::operation).optional();
    }

    public Optional<Operation> operation(UUID id) { return db.sql("SELECT * FROM operation WHERE id = ?").param(id).query(PaymentStore::operation).optional(); }
    public List<Operation> operations(UUID payment) { return db.sql("SELECT * FROM operation WHERE payment_id = ? ORDER BY id").param(payment).query(PaymentStore::operation).list(); }

    public void resolve(UUID id, OurStatus status, String providerRef, String failureCode, String by, Instant now) {
        db.sql("UPDATE operation SET status = ?, provider_ref = ?, failure_code = ?, resolved_by = ?, resolved_at = ?, next_attempt_at = NULL WHERE id = ? AND status = 'PENDING'")
                .params(status.name(), providerRef, failureCode, by, at(now), id).update();
    }

    /**
     * Takes due operations for this node. SKIP LOCKED: two nodes never wait for each other and never take the same row. The new time is a lease: if
     * this node dies, the operation is due again when it ends.
     */
    public List<Operation> claimDue(Instant now, Instant leaseUntil, int limit) {
        return db.sql("""
                UPDATE operation SET attempts = attempts + 1, next_attempt_at = :lease
                 WHERE id IN (SELECT id FROM operation WHERE status = 'PENDING' AND next_attempt_at <= :now ORDER BY next_attempt_at LIMIT :n FOR UPDATE SKIP LOCKED)
                RETURNING *""").param("lease", at(leaseUntil)).param("now", at(now)).param("n", limit).query(PaymentStore::operation).list();
    }

    /** {@code null} parks it: no more attempts from our side. */
    public void nextAttempt(UUID id, Instant when) {
        db.sql("UPDATE operation SET next_attempt_at = :w::timestamptz WHERE id = :id AND status = 'PENDING'").param("w", at(when), Types.TIMESTAMP_WITH_TIMEZONE).param("id", id).update();
    }

    public record Waiting(long pending, long parked, long oldestSeconds) {}
    public Waiting waiting(Instant now) {
        return db.sql("""
                SELECT count(*) AS pending, count(*) FILTER (WHERE next_attempt_at IS NULL) AS parked,
                       coalesce(extract(epoch FROM (?::timestamptz - min(created_at))), 0)::bigint AS oldest FROM operation WHERE status = 'PENDING'""")
                .param(at(now)).query((rs, _) -> new Waiting(rs.getLong("pending"), rs.getLong("parked"), rs.getLong("oldest"))).single();
    }

    // ---- webhooks
    public boolean webhookSeen(String eventId) { return db.sql("SELECT count(*) FROM webhook_event WHERE id = ?").param(eventId).query(Long.class).single() > 0; }

    public boolean insertWebhook(String eventId, String type, UUID operation, String outcome, String payload, Instant now) {
        return db.sql("INSERT INTO webhook_event (id, type, operation_id, outcome, payload, received_at) VALUES (?, ?, ?::uuid, ?, ?, ?) ON CONFLICT (id) DO NOTHING")
                .params(eventId, type, operation == null ? null : operation.toString(), outcome, payload, at(now)).update() == 1;
    }

    // ---- outbox
    public record OutboxRow(long id, UUID eventId, String key, String type, String payload) {}

    public void enqueue(UUID eventId, String key, String type, String payload, Instant now) {
        db.sql("INSERT INTO outbox (event_id, key, type, payload, created_at) VALUES (?, ?, ?, ?, ?)").params(eventId, key, type, payload, at(now)).update();
    }

    /** One relay at a time in the whole cluster: two would send events of one payment in any order. The lock ends with the transaction. */
    public boolean becomeRelay() { return db.sql("SELECT pg_try_advisory_xact_lock(7201)").query(Boolean.class).single(); }
    public List<OutboxRow> outbox(int limit) {
        return db.sql("SELECT * FROM outbox ORDER BY id LIMIT ?").param(limit)
                .query((rs, _) -> new OutboxRow(rs.getLong("id"), uuid(rs, "event_id"), rs.getString("key"), rs.getString("type"), rs.getString("payload"))).list();
    }
    public void deleteOutbox(List<Long> ids) { db.sql("DELETE FROM outbox WHERE id = ANY(?)").param(ids.toArray(Long[]::new)).update(); }
    public long outboxAgeMillis(Instant now) {
        return db.sql("SELECT coalesce(extract(epoch FROM (?::timestamptz - min(created_at))) * 1000, 0)::bigint FROM outbox").param(at(now)).query(Long.class).single();
    }

    // ---- rows to records
    private static Merchant merchant(ResultSet rs, int n) throws SQLException {
        return new Merchant(uuid(rs, "id"), rs.getString("name"), rs.getInt("fee_bps"), rs.getLong("fee_fixed_minor"));
    }

    private static Payment payment(ResultSet rs, int n) throws SQLException {
        return new Payment(uuid(rs, "id"), uuid(rs, "merchant_id"), rs.getString("order_ref"), rs.getString("currency"), rs.getString("card_token"), rs.getBoolean("auto_capture"),
                new PaymentState(PaymentStatus.valueOf(rs.getString("status")), rs.getLong("amount_minor"), rs.getLong("captured_minor"), rs.getLong("refunded_minor"), rs.getLong("refund_pending_minor")),
                rs.getString("provider_charge_ref"), rs.getString("decline_code"), instant(rs, "created_at"), instant(rs, "updated_at"));
    }

    static Operation operation(ResultSet rs, int n) throws SQLException {
        return new Operation(uuid(rs, "id"), uuid(rs, "payment_id"), uuid(rs, "merchant_id"), OperationType.valueOf(rs.getString("type")), rs.getLong("amount_minor"), rs.getString("currency"),
                OurStatus.valueOf(rs.getString("status")), rs.getBytes("request_hash"), rs.getString("provider_ref"), rs.getString("failure_code"), rs.getInt("attempts"),
                instant(rs, "next_attempt_at"), instant(rs, "created_at"), rs.getString("resolved_by"));
    }
}
