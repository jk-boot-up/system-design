package com.jkbootup.payment.service;

import com.jkbootup.payment.PaymentProperties;
import com.jkbootup.payment.core.Account;
import com.jkbootup.payment.core.Bookkeeping;
import com.jkbootup.payment.core.Ids;
import com.jkbootup.payment.core.Journal;
import com.jkbootup.payment.core.Reconciler;
import com.jkbootup.payment.core.Reconciler.Finding;
import com.jkbootup.payment.core.Reconciler.Ours;
import com.jkbootup.payment.core.Reconciler.OurStatus;
import com.jkbootup.payment.core.Reconciler.Result;
import com.jkbootup.payment.core.Reconciler.Row;
import com.jkbootup.payment.provider.ProviderGateway;
import com.jkbootup.payment.provider.ProviderGateway.Answer;
import com.jkbootup.payment.service.OutcomeApplier.Source;
import com.jkbootup.payment.store.LedgerStore;
import com.jkbootup.payment.store.ReconciliationStore;
import com.jkbootup.payment.store.ReconciliationStore.Break;
import com.jkbootup.payment.store.ReconciliationStore.Run;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Compares a day with the provider's report. Two parts: repair what the report can answer (operations we still wait for), then book the settlement and
 * put every difference where a person sees it. Running a day again is safe at any point: a report line is booked once, by its reference.
 */
@Service
public class ReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);
    private final ProviderGateway provider;
    private final ReconciliationStore store;
    private final LedgerStore ledger;
    private final OutcomeApplier applier;
    private final TransactionTemplate tx;
    private final Ids ids;
    private final Clock clock;
    private final PaymentProperties props;

    public ReconciliationService(ProviderGateway provider, ReconciliationStore store, LedgerStore ledger, OutcomeApplier applier, TransactionTemplate tx, Ids ids, Clock clock, PaymentProperties props) {
        this.provider = provider; this.store = store; this.ledger = ledger; this.applier = applier; this.tx = tx; this.ids = ids; this.clock = clock; this.props = props;
    }

    @Scheduled(cron = "${payment.reconciliation.cron}", zone = "UTC")
    void nightly() {
        LocalDate yesterday = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).minusDays(1);
        Run r = run(yesterday);
        log.info("reconciled {}: {} rows, {} matched, {} repaired, {} new breaks", yesterday, r.rowsRead(), r.matched(), r.repaired(), r.breaksNew());
    }

    public Run run(LocalDate day) {
        List<Row> report = provider.settlementReport(day);
        int repaired = repair(report);
        return tx.execute(_ -> book(day, report, repaired));
    }

    /** An operation we are still waiting for is in the report: that is the certain answer we did not get. One small transaction each. */
    private int repair(List<Row> report) {
        int repaired = 0;
        Map<UUID, Ours> known = known(report);
        for (Row row : report) {
            UUID key = key(row);
            Ours o = key == null ? null : known.get(key);
            if (o == null || o.status() != OurStatus.PENDING || o.type() != row.type()) continue;
            // With our amount: the capture did happen. If the report's amount differs, that difference is booked as a break below.
            var applied = applier.apply(o.operationId(), new Answer.Succeeded(row.providerRef(), o.amount()), Source.RECONCILIATION);
            if (applied.result() == OutcomeApplier.Result.APPLIED) repaired++;
        }
        return repaired;
    }

    private Run book(LocalDate day, List<Row> report, int repaired) {
        store.lockRuns();
        Set<String> booked = store.booked(report.stream().map(Row::providerRef).toList());
        List<Row> fresh = report.stream().filter(r -> !booked.contains(r.providerRef())).toList();
        Instant end = day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        // The provider's clock and ours differ, and a capture just before midnight may be in tomorrow's file: the last stretch of the day is not expected yet.
        List<Ours> expected = store.unsettled(end.minus(Duration.ofDays(31)), end.minus(props.reconciliation().cutoffGrace()));
        List<Result> results = Reconciler.compare(fresh, known(fresh), expected);

        Instant now = clock.instant();
        UUID run = ids.next();
        for (Journal j : Reconciler.book(run.toString(), results)) ledger.post(j, now);
        List<Result> breaks = results.stream().filter(r -> r.finding() != Finding.MATCHED && r.finding() != Finding.PENDING_HERE).toList();
        int matched = (int) results.stream().filter(r -> r.finding() == Finding.MATCHED).count();
        store.insert(new Run(run, day, report.size(), fresh.size(), matched, repaired, breaks.size(), now));
        store.insertRows(run, results);
        for (Result b : breaks) store.insertBreak(ids.next(), run, b, now);
        store.closeArrived(day, now);
        return new Run(run, day, report.size(), fresh.size(), matched, repaired, breaks.size(), now);
    }

    public enum Target { WRITE_OFF, PROVIDER_RECEIVABLE }

    /** A person has found the reason. The amount leaves suspense with a journal of its own; nothing that was booked before is changed. */
    @Transactional
    public Break resolve(UUID id, Target target, String note) {
        Break b = store.lockBreak(id).orElseThrow(() -> new ApiException(404, "break_not_found", "no such break"));
        if (!b.status().equals("OPEN")) throw new ApiException(409, "already_resolved", "resolved: " + b.resolution());
        Account to = target == Target.WRITE_OFF ? Account.writeOff(b.currency()) : Account.providerReceivable(b.currency());
        Instant now = clock.instant();
        if (b.suspense() != 0) ledger.post(Bookkeeping.adjustment(b.id().toString(), b.currency(), b.suspense(), to), now);
        store.resolve(id, target + ": " + note, now);
        return store.lockBreak(id).orElseThrow();
    }

    private Map<UUID, Ours> known(Collection<Row> rows) { return store.operations(rows.stream().map(ReconciliationService::key).filter(Objects::nonNull).toList()); }
    private static UUID key(Row r) { try { return UUID.fromString(r.operationKey()); } catch (IllegalArgumentException e) { return null; } }
}
