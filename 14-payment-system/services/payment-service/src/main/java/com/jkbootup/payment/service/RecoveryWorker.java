package com.jkbootup.payment.service;

import com.jkbootup.payment.PaymentProperties;
import com.jkbootup.payment.core.Backoff;
import com.jkbootup.payment.provider.ProviderGateway.Answer;
import com.jkbootup.payment.service.OutcomeApplier.Source;
import com.jkbootup.payment.store.PaymentStore;
import com.jkbootup.payment.store.PaymentStore.Operation;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Finishes what a timeout or a crash has left open: takes due operations and sends the same command with the same key again. Runs on every node.
 * After the last attempt an operation is parked, never failed: only the provider, by webhook or by report, can say what became of the money.
 */
@Service
public class RecoveryWorker {
    private static final Logger log = LoggerFactory.getLogger(RecoveryWorker.class);
    private final PaymentStore store;
    private final PaymentService payments;
    private final OutcomeApplier applier;
    private final Backoff backoff;
    private final Clock clock;
    private final PaymentProperties props;

    public RecoveryWorker(PaymentStore store, PaymentService payments, OutcomeApplier applier, Backoff backoff, Clock clock, PaymentProperties props) {
        this.store = store; this.payments = payments; this.applier = applier; this.backoff = backoff; this.clock = clock; this.props = props;
    }

    @Scheduled(fixedDelayString = "${payment.recovery.interval}")
    void tick() {
        if (!props.recovery().enabled()) return;
        try {
            while (once() == props.recovery().batch()) { }
        } catch (RuntimeException e) {
            log.warn("recovery round failed, the next one tries again: {}", e.toString());
        }
    }

    /** One batch; returns how many operations it took. */
    public int once() {
        Instant now = clock.instant();
        List<Operation> due = store.claimDue(now, now.plus(props.provider().timeout().multipliedBy(3)), props.recovery().batch());
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Operation op : due) threads.submit(() -> {
                try { retry(op); } catch (RuntimeException e) { log.warn("operation {} stays open: {}", op.id(), e.toString()); }
            });
        }
        return due.size();
    }

    private void retry(Operation op) {
        Answer answer = payments.ask(op);
        if (!(answer instanceof Answer.Unknown u)) {
            applier.apply(op.id(), answer, Source.RECOVERY).next().ifPresent(next -> payments.drive(next, Source.RECOVERY));
            return;
        }
        boolean last = op.attempts() >= props.recovery().maxAttempts();
        if (last) log.error("operation {} parked after {} attempts ({}): waiting for a webhook or the settlement report", op.id(), op.attempts(), u.why());
        store.nextAttempt(op.id(), last ? null : clock.instant().plus(backoff.after(op.attempts())));
    }
}
