package com.jkbootup.payment.service;

import static com.jkbootup.payment.core.OperationType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.payment.core.Account;
import com.jkbootup.payment.core.Journal;
import com.jkbootup.payment.core.Money;
import com.jkbootup.payment.core.Reconciler.Row;
import com.jkbootup.payment.provider.ProviderGateway.Answer;
import com.jkbootup.payment.service.OutcomeApplier.Source;
import com.jkbootup.payment.service.PaymentService.NewPayment;
import com.jkbootup.payment.service.PayoutService.Payout;
import com.jkbootup.payment.service.ReconciliationService.Target;
import com.jkbootup.payment.store.LedgerStore;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** The books: what the database refuses, balances under concurrency, payouts, and the daily comparison. After every test the auditor's questions must all be answered with yes. */
@Tag("containers")
class LedgerIT extends ContainerTest {

    @AfterEach void theBooksAreRight() { assertThat(ledger.audit()).allSatisfy(c -> assertThat(c.ok()).as(c.name() + ": " + c.detail()).isTrue()); }

    private LocalDate today() { return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC); }
    private Row report(UUID payment) { var o = last(payment); return row(o, o.amount(), 20); }

    // ---- what the database refuses, whatever the program does
    @Test void theDatabaseRefusesAJournalThatDoesNotBalance() {
        assertThatThrownBy(() -> tx.executeWithoutResult(_ -> {
            long id = db.sql("INSERT INTO journal (source_key, kind, created_at) VALUES ('by-hand', 'CAPTURE', now()) RETURNING id").query(Long.class).single();
            long account = db.sql("INSERT INTO account (code, kind, currency) VALUES ('test:EUR', 'ASSET', 'EUR') RETURNING id").query(Long.class).single();
            db.sql("INSERT INTO journal_line (journal_id, account_id, currency, amount_minor) VALUES (?, ?, 'EUR', 100), (?, ?, 'EUR', -99)").params(id, account, id, account).update();
        })).rootCause().hasMessageContaining("is not balanced: 2 lines, off by 1");
        assertThat(db.sql("SELECT count(*) FROM journal WHERE source_key = 'by-hand'").query(Long.class).single()).isZero();
    }

    @Test void theLedgerCanOnlyGrow() {
        pay(shop(), 1_000);
        for (String sql : List.of("UPDATE journal_line SET amount_minor = 1", "DELETE FROM journal_line", "DELETE FROM journal", "TRUNCATE journal_line"))
            assertThatThrownBy(() -> db.sql(sql).update()).isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("append-only");
        assertThatThrownBy(() -> db.sql("INSERT INTO journal_line (journal_id, account_id, currency, amount_minor) SELECT journal_id, account_id, currency, 5 FROM journal_line LIMIT 1").update())
                .rootCause().hasMessageContaining("is closed");
    }

    @Test void theDatabaseRefusesMoreRefundsThanCapturedMoney() {
        UUID id = pay(shop(), 1_000).payment().id();
        assertThatThrownBy(() -> db.sql("UPDATE payment SET refunded_minor = 1001 WHERE id = ?").param(id).update()).isInstanceOf(DataAccessException.class);
    }

    @Test void theSameFactIsBookedOnce() {
        Journal j = Journal.of(Journal.Kind.ADJUSTMENT, "fact:" + UUID.randomUUID(), null).debit(Account.bank("CHF"), 5).credit(Account.writeOff("CHF"), 5).build();
        long before = ledger.balance("bank:CHF");
        assertThat(tx.<Boolean>execute(_ -> ledger.post(j, clock.instant()))).isTrue();
        assertThat(tx.<Boolean>execute(_ -> ledger.post(j, clock.instant()))).isFalse();
        assertThat(ledger.balance("bank:CHF")).isEqualTo(before + 5);
    }

    // ---- balances
    @Test void aCheckpointDoesNotLoseATransactionThatCommitsLate() throws Exception {
        Shop s = shop(0, 0);
        pay(s, 1_000);
        String code = Account.merchantPayable(s.id(), "EUR").code();
        try (Connection slow = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            slow.setAutoCommit(false);
            slow.createStatement().execute("WITH j AS (INSERT INTO journal (source_key, kind, created_at) VALUES ('slow:" + s.id() + "', 'ADJUSTMENT', now()) RETURNING id) SELECT id FROM j");
            slow.createStatement().execute("INSERT INTO journal_line (journal_id, account_id, currency, amount_minor) SELECT j.id, a.id, 'EUR', CASE WHEN a.code = '" + code + "' THEN -70 ELSE 70 END FROM journal j, account a WHERE j.source_key = 'slow:"
                    + s.id() + "' AND a.code IN ('" + code + "', 'provider_receivable:EUR')");
            pay(s, 500);                                                        // larger line ids, and committed before the slow one
            ledger.checkpoint(clock.instant());
            assertThat(owed(s)).isEqualTo(1_500);
            slow.commit();
        }
        assertThat(owed(s)).as("the late 70 has smaller line ids than the checkpoint has seen, and still counts").isEqualTo(1_570);
        ledger.checkpoint(clock.instant());
        assertThat(owed(s)).isEqualTo(1_570);
        // That slow booking went past the payment tables on purpose; the receivable side is real, so the books stay balanced.
    }

    @Test void checkpointsWhileThirtyPaymentsRun() throws Exception {
        Shop s = shop(0, 0);
        together(40, i -> () -> i % 4 == 0 ? ledger.checkpoint(clock.instant()) : pay(s, 100));
        assertThat(owed(s)).isEqualTo(3_000);
        ledger.checkpoint(clock.instant());
        assertThat(owed(s)).isEqualTo(3_000);
    }

    // ---- payouts
    @Test void thirtyPayoutsAtOnceNeverPayMoreThanThereIs() throws Exception {
        Shop s = shop(0, 0);
        pay(s, 1_000);
        var results = together(30, _ -> () -> payouts.pay(s.id(), Money.of(90, "EUR"), key()));
        assertThat(results.stream().filter(Payout.class::isInstance)).hasSize(11);
        assertThat(owed(s)).isEqualTo(1_000 - 11 * 90);
    }

    @Test void theSamePayoutKeyPaysOnce() throws Exception {
        Shop s = shop(0, 0);
        pay(s, 1_000);
        String key = key();
        var results = together(12, _ -> () -> payouts.pay(s.id(), Money.of(400, "EUR"), key).id());
        assertThat(results.stream().distinct()).hasSize(1);
        assertThat(owed(s)).isEqualTo(600);
        assertThatThrownBy(() -> payouts.pay(s.id(), Money.of(401, "EUR"), key)).extracting("code").isEqualTo("idempotency_key_reused");
    }

    @Test void aCaptureDoesNotWaitForAPayoutThatIsBeingDecided() throws Exception {
        Shop s = shop(0, 0);
        pay(s, 1_000);
        String code = Account.merchantPayable(s.id(), "EUR").code();
        tx.executeWithoutResult(_ -> {
            ledger.lockAccount(code);
            // Another thread, another connection: it must finish while this transaction still holds the account.
            assertThat(java.util.concurrent.CompletableFuture.supplyAsync(() -> pay(s, 500)).orTimeout(5, java.util.concurrent.TimeUnit.SECONDS).join().payment().state().captured()).isEqualTo(500);
        });
    }

    // ---- the daily comparison
    @Test void aCleanDayIsSettledOnceHoweverOftenItRuns() {
        clock.advance(Duration.ofDays(40));
        Shop s = shop();
        UUID a = pay(s, 10_000).payment().id(), b = pay(s, 5_000).payment().id();
        provider.reports.put(today(), List.of(report(a), report(b)));
        long bank = ledger.balance("bank:EUR"), receivable = ledger.balance("provider_receivable:EUR");
        var run = reconciliation.run(today());
        assertThat(run.matched()).isEqualTo(2);
        assertThat(run.breaksNew()).isZero();
        assertThat(ledger.balance("bank:EUR") - bank).isEqualTo(14_960);
        assertThat(ledger.balance("provider_receivable:EUR") - receivable).isEqualTo(-15_000);
        var again = reconciliation.run(today());
        assertThat(again.rowsNew()).isZero();
        assertThat(ledger.balance("bank:EUR") - bank).isEqualTo(14_960);
    }

    @Test void theReportRepairsACaptureNobodyHadAnAnswerFor() {
        clock.advance(Duration.ofDays(40));
        Shop s = shop(0, 0);
        String token = token();
        provider.scripts.put(token, c -> { Answer a = provider.perform(c); return c.type() == CAPTURE ? new Answer.Unknown("http_503") : a; });
        UUID id = payments.pay(s.id(), key(), new NewPayment("order", 4_200, "EUR", token, true)).payment().id();
        assertThat(owed(s)).isZero();
        provider.reports.put(today(), List.of(report(id)));
        var run = reconciliation.run(today());
        assertThat(run.repaired()).isEqualTo(1);
        assertThat(run.matched()).isEqualTo(1);
        assertThat(last(id).resolvedBy()).isEqualTo("RECONCILIATION");
        assertThat(owed(s)).isEqualTo(4_200);
    }

    @Test void differencesWaitInSuspenseUntilAPersonExplainsThem() {
        clock.advance(Duration.ofDays(40));
        Shop s = shop(0, 0);
        var differs = last(pay(s, 5_000).payment().id());
        long before = ledger.balance("suspense:EUR"), lost = ledger.balance("write_off:EUR");
        provider.reports.put(today(), List.of(row(differs, 4_999, 20), new Row("stray-" + UUID.randomUUID(), "nobody", CAPTURE, 700, 0, "EUR")));
        assertThat(reconciliation.run(today()).breaksNew()).isEqualTo(2);
        assertThat(ledger.balance("suspense:EUR") - before).isEqualTo(1 - 700);
        assertThat(reconciliation.run(today()).breaksNew()).as("running again finds nothing new").isZero();
        UUID brk = db.sql("SELECT id FROM reconciliation_break WHERE operation_id = ?").param(differs.id()).query(UUID.class).single();
        assertThat(reconciliation.resolve(brk, Target.WRITE_OFF, "rounding at the provider").status()).isEqualTo("RESOLVED");
        assertThat(ledger.balance("write_off:EUR") - lost).isEqualTo(1);
        assertThatThrownBy(() -> reconciliation.resolve(brk, Target.WRITE_OFF, "again")).extracting("code").isEqualTo("already_resolved");
    }

    @Test void aCaptureMissingInTodaysReportIsClosedByTomorrows() {
        clock.advance(Duration.ofDays(40));
        UUID id = pay(shop(), 800).payment().id();
        LocalDate day = today();
        assertThat(reconciliation.run(day).breaksNew()).isEqualTo(1);
        clock.advance(Duration.ofDays(1));
        assertThat(reconciliation.run(day).breaksNew()).isEqualTo(1);           // still missing, but it is the same break
        assertThat(db.sql("SELECT count(*) FROM reconciliation_break WHERE operation_id = ?").param(last(id).id()).query(Long.class).single()).isEqualTo(1);
        provider.reports.put(today(), List.of(report(id)));
        reconciliation.run(today());
        assertThat(db.sql("SELECT status || ': ' || resolution FROM reconciliation_break WHERE operation_id = ?").param(last(id).id()).query(String.class).single()).startsWith("RESOLVED: arrived with the report of");
    }

    @Test void aRefusalThatTheReportContradictsIsForAPerson() {
        clock.advance(Duration.ofDays(40));
        Shop s = shop();
        UUID id = authorize(s, 900).payment().id();
        var capture = store.operation(payments.begin(s.id(), id, CAPTURE, 900L, key()).operationId()).orElseThrow();
        applier.apply(capture.id(), new Answer.Failed("not_capturable"), Source.API);
        provider.reports.put(today(), List.of(row(capture, 900, 0)));
        reconciliation.run(today());
        assertThat(db.sql("SELECT kind FROM reconciliation_break WHERE operation_id = ?").param(capture.id()).query(String.class).single()).isEqualTo("CONTRADICTED");
        assertThat(owed(s)).as("no money is credited on a contradiction").isZero();
    }

    @Test void twoRunsOfOneDayAtTheSameTimeBookItOnce() throws Exception {
        clock.advance(Duration.ofDays(40));
        UUID id = pay(shop(), 3_000).payment().id();
        provider.reports.put(today(), List.of(report(id)));
        long bank = ledger.balance("bank:EUR");
        together(4, _ -> () -> reconciliation.run(today()));
        assertThat(ledger.balance("bank:EUR") - bank).isEqualTo(2_980);
    }
}
