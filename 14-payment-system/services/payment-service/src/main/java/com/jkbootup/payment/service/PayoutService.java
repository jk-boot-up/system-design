package com.jkbootup.payment.service;

import com.jkbootup.payment.core.Account;
import com.jkbootup.payment.core.Bookkeeping;
import com.jkbootup.payment.core.Fingerprint;
import com.jkbootup.payment.core.Ids;
import com.jkbootup.payment.core.Money;
import com.jkbootup.payment.store.LedgerStore;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Pays a merchant what we owe. The only place that decides on a balance, and therefore the only one that has to lock an account. */
@Service
public class PayoutService {
    public record Payout(UUID id, long amount, String currency, boolean replayed) {}
    private final JdbcClient db;
    private final LedgerStore ledger;
    private final Ids ids;
    private final Clock clock;

    public PayoutService(JdbcClient db, LedgerStore ledger, Ids ids, Clock clock) { this.db = db; this.ledger = ledger; this.ids = ids; this.clock = clock; }

    @Transactional
    public Payout pay(UUID merchant, Money amount, String key) {
        String account = Account.merchantPayable(merchant, amount.currency()).code();
        ledger.lockAccount(account);                                       // before reading: the balance must not change between the check and the journal
        byte[] hash = Fingerprint.of("payout", amount.minor(), amount.currency());
        Optional<Payout> before = db.sql("SELECT id, request_hash FROM payout WHERE merchant_id = ? AND idempotency_key = ?").params(merchant, key).query((rs, _) -> {
            if (!MessageDigest.isEqual(rs.getBytes("request_hash"), hash)) throw new ApiException(422, "idempotency_key_reused", "this Idempotency-Key was used for a different request");
            return new Payout(rs.getObject("id", UUID.class), amount.minor(), amount.currency(), true);
        }).optional();
        if (before.isPresent()) return before.get();
        long owed = -ledger.balance(account);                              // a debt is a credit, and credits are negative
        if (amount.minor() > owed) throw new ApiException(409, "insufficient_balance", "the balance is " + Money.of(owed, amount.currency()).display());
        UUID id = ids.next();
        Instant now = clock.instant();
        db.sql("INSERT INTO payout (id, merchant_id, currency, amount_minor, idempotency_key, request_hash, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(id, merchant, amount.currency(), amount.minor(), key, hash, now.atOffset(java.time.ZoneOffset.UTC)).update();
        ledger.post(Bookkeeping.payout(id, merchant, amount), now);
        return new Payout(id, amount.minor(), amount.currency(), false);
    }
}
