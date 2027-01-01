package com.jkbootup.payment.store;

import static com.jkbootup.payment.store.Sql.at;
import static com.jkbootup.payment.store.Sql.instant;
import static com.jkbootup.payment.store.Sql.uuid;

import com.jkbootup.payment.core.OperationType;
import com.jkbootup.payment.core.Reconciler.Ours;
import com.jkbootup.payment.core.Reconciler.OurStatus;
import com.jkbootup.payment.core.Reconciler.Result;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of the daily comparison with the provider. */
@Repository
public class ReconciliationStore {
    public record Run(UUID id, LocalDate date, int rowsRead, int rowsNew, int matched, int repaired, int breaksNew, Instant at) {}
    public record Break(UUID id, UUID runId, String kind, String subject, UUID operationId, String currency, long suspense, String status, String resolution, Instant createdAt) {}

    private static final String OURS = """
            SELECT o.id, o.type, o.status, o.amount_minor, o.currency, s.provider_ref IS NOT NULL AS settled
              FROM operation o LEFT JOIN settlement_row s ON s.operation_id = o.id WHERE\s""";

    private final JdbcClient db;

    public ReconciliationStore(JdbcClient db) { this.db = db; }

    /** Runs wait for each other; the second one then finds the rows of the one before it. */
    public void lockRuns() { db.sql("SELECT pg_advisory_xact_lock(7202)").query((_, _) -> 1).single(); }

    public Set<String> booked(Collection<String> refs) {
        return new HashSet<>(db.sql("SELECT provider_ref FROM settlement_row WHERE provider_ref = ANY(?)").param(refs.toArray(String[]::new)).query(String.class).list());
    }

    public Map<UUID, Ours> operations(Collection<UUID> ids) {
        return db.sql(OURS + "o.id = ANY(?)").param(ids.toArray(UUID[]::new)).query(ReconciliationStore::ours).list().stream().collect(Collectors.toMap(Ours::operationId, Function.identity()));
    }

    public List<Ours> unsettled(Instant from, Instant before) {
        return db.sql(OURS + "o.status = 'SUCCEEDED' AND o.type IN ('CAPTURE', 'REFUND') AND o.resolved_at >= ? AND o.resolved_at < ? AND s.provider_ref IS NULL")
                .params(at(from), at(before)).query(ReconciliationStore::ours).list();
    }

    public void insert(Run r) {
        db.sql("INSERT INTO reconciliation_run (id, report_date, rows_read, rows_new, matched, repaired, breaks_new, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(r.id(), r.date(), r.rowsRead(), r.rowsNew(), r.matched(), r.repaired(), r.breaksNew(), at(r.at())).update();
    }

    public void insertRows(UUID run, List<Result> results) {
        List<Result> rows = results.stream().filter(r -> r.row() != null).toList();
        db.sql("""
                INSERT INTO settlement_row (provider_ref, run_id, operation_id, type, gross_minor, fee_minor, currency)
                SELECT ref, ?, op, type, gross, fee, cur FROM unnest(?::text[], ?::uuid[], ?::text[], ?::bigint[], ?::bigint[], ?::text[]) AS t(ref, op, type, gross, fee, cur)""")
                .params(run, rows.stream().map(r -> r.row().providerRef()).toArray(String[]::new), rows.stream().map(r -> r.ours() == null ? null : r.ours().operationId()).toArray(UUID[]::new),
                        rows.stream().map(r -> r.row().type().name()).toArray(String[]::new), rows.stream().map(r -> r.row().gross()).toArray(Long[]::new),
                        rows.stream().map(r -> r.row().fee()).toArray(Long[]::new), rows.stream().map(r -> r.row().currency()).toArray(String[]::new)).update();
    }

    /** True if the break is new. The same missing operation is reported once, not every night. */
    public boolean insertBreak(UUID id, UUID run, Result r, Instant now) {
        String subject = r.row() != null ? r.row().providerRef() : r.ours().operationId().toString();
        return db.sql("""
                INSERT INTO reconciliation_break (id, run_id, kind, subject, operation_id, currency, suspense_minor, created_at) VALUES (?, ?, ?, ?, ?::uuid, ?, ?, ?)
                ON CONFLICT (kind, subject) DO NOTHING""")
                .params(id, run, r.finding().name(), subject, r.ours() == null ? null : r.ours().operationId().toString(), r.currency(), r.suspense(), at(now)).update() == 1;
    }

    /** Operations that were missing in an earlier report and are in this one. */
    public int closeArrived(LocalDate date, Instant now) {
        return db.sql("""
                UPDATE reconciliation_break b SET status = 'RESOLVED', resolution = ?, resolved_at = ?
                 WHERE b.status = 'OPEN' AND b.kind = 'MISSING_AT_PROVIDER' AND EXISTS (SELECT 1 FROM settlement_row s WHERE s.operation_id = b.operation_id)""")
                .params("arrived with the report of " + date, at(now)).update();
    }

    public Optional<Break> lockBreak(UUID id) { return db.sql("SELECT * FROM reconciliation_break WHERE id = ? FOR UPDATE").param(id).query(ReconciliationStore::brk).optional(); }
    public void resolve(UUID id, String resolution, Instant now) {
        db.sql("UPDATE reconciliation_break SET status = 'RESOLVED', resolution = ?, resolved_at = ? WHERE id = ?").params(resolution, at(now), id).update();
    }
    public List<Break> open() { return db.sql("SELECT * FROM reconciliation_break WHERE status = 'OPEN' ORDER BY created_at, subject LIMIT 500").query(ReconciliationStore::brk).list(); }
    public long openCount() { return db.sql("SELECT count(*) FROM reconciliation_break WHERE status = 'OPEN'").query(Long.class).single(); }

    private static Ours ours(ResultSet rs, int n) throws SQLException {
        return new Ours(uuid(rs, "id"), OperationType.valueOf(rs.getString("type")), OurStatus.valueOf(rs.getString("status")), rs.getLong("amount_minor"), rs.getString("currency"), rs.getBoolean("settled"));
    }
    private static Break brk(ResultSet rs, int n) throws SQLException {
        return new Break(uuid(rs, "id"), uuid(rs, "run_id"), rs.getString("kind"), rs.getString("subject"), uuid(rs, "operation_id"), rs.getString("currency"), rs.getLong("suspense_minor"),
                rs.getString("status"), rs.getString("resolution"), instant(rs, "created_at"));
    }
}
