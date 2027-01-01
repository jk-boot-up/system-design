package com.jkbootup.payment.store;

import static com.jkbootup.payment.store.Sql.at;
import static com.jkbootup.payment.store.Sql.instant;

import com.jkbootup.payment.core.Account;
import com.jkbootup.payment.core.Journal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Writes journals and reads balances. Writing only ever inserts: no balance row is updated, so a thousand captures that all touch the same
 * fee account do not wait for each other.
 */
@Repository
public class LedgerStore {
    public record Entry(long journalId, String kind, String account, long amount, String currency, Instant at) {}
    public record Balance(String account, String kind, String currency, long amount) {}

    private final JdbcClient db;
    private final Map<String, Long> accountIds = new ConcurrentHashMap<>();

    public LedgerStore(JdbcClient db) { this.db = db; }

    /** Books inside the caller's transaction, so the payment and its journal commit together or not at all. False: this fact is in the books already. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean post(Journal j, Instant now) {
        // Sorted, so that two transactions that both create accounts take the unique index entries in the same order.
        List<Journal.Line> lines = j.lines().stream().sorted(Comparator.comparing(l -> l.account().code())).toList();
        Long[] accounts = lines.stream().map(l -> id(l.account())).toArray(Long[]::new);
        Optional<Long> id = db.sql("INSERT INTO journal (source_key, kind, payment_id, created_at) VALUES (?, ?, ?::uuid, ?) ON CONFLICT (source_key) DO NOTHING RETURNING id")
                .params(j.sourceKey(), j.kind().name(), j.paymentId() == null ? null : j.paymentId().toString(), at(now)).query(Long.class).optional();
        if (id.isEmpty()) return false;
        db.sql("INSERT INTO journal_line (journal_id, account_id, currency, amount_minor) SELECT ?, * FROM unnest(?::bigint[], ?::text[], ?::bigint[])")
                .params(id.get(), accounts, lines.stream().map(l -> l.account().currency()).toArray(String[]::new), lines.stream().map(Journal.Line::amount).toArray(Long[]::new)).update();
        return true;
    }

    private long id(Account a) {
        Long known = accountIds.get(a.code());
        if (known != null) return known;
        db.sql("INSERT INTO account (code, kind, currency, merchant_id) VALUES (?, ?, ?, ?::uuid) ON CONFLICT (code) DO NOTHING")
                .params(a.code(), a.kind().name(), a.currency(), a.merchantId() == null ? null : a.merchantId().toString()).update();
        long id = db.sql("SELECT id FROM account WHERE code = ?").param(a.code()).query(Long.class).single();
        // Remember it only after the commit: a rollback takes the new account with it.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { accountIds.put(a.code(), id); }
        });
        return id;
    }

    public long balance(String accountCode) {
        return db.sql("SELECT balance_minor FROM account_balance WHERE code = ?").param(accountCode).query(Long.class).optional().orElse(0L);
    }

    /**
     * Serializes payouts of one merchant. NO KEY UPDATE and not UPDATE: every new ledger line takes a KEY SHARE lock on its account through the foreign
     * key, and only the weaker lock lets captures go on while a payout is being decided.
     */
    public void lockAccount(String code) { db.sql("SELECT id FROM account WHERE code = ? FOR NO KEY UPDATE").param(code).query(Long.class).optional(); }

    public List<Balance> merchantBalances(UUID merchant) {
        return db.sql("SELECT * FROM account_balance WHERE merchant_id = ? ORDER BY currency").param(merchant)
                .query((rs, _) -> new Balance(rs.getString("code"), rs.getString("kind"), rs.getString("currency"), rs.getLong("balance_minor"))).list();
    }

    public List<Balance> platformBalances() {
        return db.sql("SELECT * FROM account_balance WHERE merchant_id IS NULL ORDER BY code")
                .query((rs, _) -> new Balance(rs.getString("code"), rs.getString("kind"), rs.getString("currency"), rs.getLong("balance_minor"))).list();
    }

    public List<Entry> entries(UUID payment) {
        return db.sql("""
                SELECT j.id, j.kind, a.code, l.amount_minor, l.currency, j.created_at FROM journal j JOIN journal_line l ON l.journal_id = j.id JOIN account a ON a.id = l.account_id
                 WHERE j.payment_id = ? ORDER BY j.id, l.amount_minor DESC""").param(payment)
                .query((rs, _) -> new Entry(rs.getLong("id"), rs.getString("kind"), rs.getString("code"), rs.getLong("amount_minor"), rs.getString("currency"), instant(rs, "created_at"))).list();
    }

    /**
     * Folds finished lines into the checkpoint, so that reading a balance adds up a minute of lines and not a year. One statement, one snapshot:
     * its xmin is the oldest transaction still running, everything below is finished and visible. Two nodes may do this at once; the newer horizon wins.
     */
    public int checkpoint(Instant now) {
        return db.sql("""
                WITH h AS (SELECT pg_snapshot_xmin(pg_current_snapshot()) AS xmin)
                INSERT INTO balance_checkpoint AS b (account_id, balance_minor, horizon, taken_at)
                SELECT a.id, coalesce(c.balance_minor, 0) + sum(l.amount_minor), h.xmin, ?
                  FROM h CROSS JOIN account a LEFT JOIN balance_checkpoint c ON c.account_id = a.id
                  JOIN journal_line l ON l.account_id = a.id AND l.xid >= coalesce(c.horizon, '0'::xid8) AND l.xid < h.xmin
                 GROUP BY a.id, c.balance_minor, h.xmin
                ON CONFLICT (account_id) DO UPDATE SET balance_minor = excluded.balance_minor, horizon = excluded.horizon, taken_at = excluded.taken_at
                 WHERE b.horizon < excluded.horizon""").param(at(now)).update();
    }

    // ---- the auditor's questions
    public record Check(String name, boolean ok, String detail) {}

    public List<Check> audit() {
        return List.of(
                check("every journal adds up to zero", "SELECT count(*) FROM (SELECT journal_id FROM journal_line GROUP BY journal_id, currency HAVING sum(amount_minor) <> 0) x", "journals out of balance"),
                check("all accounts together add up to zero", "SELECT count(*) FROM (SELECT currency FROM journal_line GROUP BY currency HAVING sum(amount_minor) <> 0) x", "currencies out of balance"),
                check("payments agree with the ledger", """
                        SELECT count(*) FROM payment p LEFT JOIN (
                            SELECT j.payment_id, sum(l.amount_minor) FILTER (WHERE j.kind = 'CAPTURE') AS captured, -sum(l.amount_minor) FILTER (WHERE j.kind = 'REFUND') AS refunded
                              FROM journal j JOIN journal_line l ON l.journal_id = j.id JOIN account a ON a.id = l.account_id AND a.code LIKE 'provider_receivable:%'
                             WHERE j.payment_id IS NOT NULL GROUP BY j.payment_id) b ON b.payment_id = p.id
                         WHERE p.captured_minor <> coalesce(b.captured, 0) OR p.refunded_minor <> coalesce(b.refunded, 0)""", "payments differ"),
                check("checkpoints agree with the lines", """
                        SELECT count(*) FROM account_balance b WHERE b.balance_minor <> (SELECT coalesce(sum(amount_minor), 0) FROM journal_line l WHERE l.account_id = b.account_id)""", "accounts differ"),
                check("open breaks explain suspense", """
                        SELECT count(*) FROM account_balance b WHERE b.code LIKE 'suspense:%'
                           AND b.balance_minor <> (SELECT coalesce(sum(suspense_minor), 0) FROM reconciliation_break r WHERE r.status = 'OPEN' AND r.currency = b.currency)""", "currencies differ"));
    }

    private Check check(String name, String countOfProblems, String unit) {
        long n = db.sql(countOfProblems).query(Long.class).single();
        return new Check(name, n == 0, n + " " + unit);
    }
}
