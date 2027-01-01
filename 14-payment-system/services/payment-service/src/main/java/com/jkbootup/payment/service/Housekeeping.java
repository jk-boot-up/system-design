package com.jkbootup.payment.service;

import com.jkbootup.payment.store.LedgerStore;
import com.jkbootup.payment.store.PaymentStore;
import com.jkbootup.payment.store.ReconciliationStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Folds the ledger into checkpoints, and measures the things that go wrong quietly: money without an answer, events that wait, open breaks. */
@Component
public class Housekeeping {
    private static final Logger log = LoggerFactory.getLogger(Housekeeping.class);
    private final LedgerStore ledger;
    private final PaymentStore payments;
    private final ReconciliationStore reconciliation;
    private final Clock clock;
    private final AtomicLong pending, parked, oldest, outboxAge, breaks;

    public Housekeeping(LedgerStore ledger, PaymentStore payments, ReconciliationStore reconciliation, Clock clock, MeterRegistry meters) {
        this.ledger = ledger; this.payments = payments; this.reconciliation = reconciliation; this.clock = clock;
        pending = meters.gauge("payment.operations.pending", new AtomicLong());
        parked = meters.gauge("payment.operations.parked", new AtomicLong());
        oldest = meters.gauge("payment.operations.oldest.seconds", new AtomicLong());
        outboxAge = meters.gauge("payment.outbox.age.ms", new AtomicLong());
        breaks = meters.gauge("payment.reconciliation.breaks.open", new AtomicLong());
    }

    @Scheduled(fixedDelayString = "${payment.ledger.checkpoint-interval}", initialDelayString = "${payment.ledger.checkpoint-interval}")
    void checkpoint() {
        try { ledger.checkpoint(clock.instant()); } catch (RuntimeException e) { log.warn("checkpoint skipped: {}", e.toString()); }
    }

    @Scheduled(fixedDelay = 5000)
    void measure() {
        try {
            var w = payments.waiting(clock.instant());
            pending.set(w.pending()); parked.set(w.parked()); oldest.set(w.oldestSeconds());
            outboxAge.set(payments.outboxAgeMillis(clock.instant()));
            breaks.set(reconciliation.openCount());
        } catch (RuntimeException e) { log.warn("gauges not refreshed: {}", e.toString()); }
    }
}
