package com.jkbootup.payment.service;

import com.jkbootup.payment.PaymentProperties;
import com.jkbootup.payment.core.Bookkeeping;
import com.jkbootup.payment.core.Ids;
import com.jkbootup.payment.core.Money;
import com.jkbootup.payment.core.OperationType;
import com.jkbootup.payment.core.PaymentState;
import com.jkbootup.payment.core.Reconciler.OurStatus;
import com.jkbootup.payment.provider.ProviderGateway.Answer;
import com.jkbootup.payment.store.LedgerStore;
import com.jkbootup.payment.store.PaymentStore;
import com.jkbootup.payment.store.PaymentStore.Operation;
import com.jkbootup.payment.store.PaymentStore.Payment;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one door through which a provider's answer enters the books. The answer of the call, a retry, a webhook and the daily report all end here, in any
 * order and as often as they like. The one that comes first changes state, ledger and outbox in one transaction; the others find the operation resolved.
 */
@Service
public class OutcomeApplier {
    public enum Source { API, RECOVERY, WEBHOOK, RECONCILIATION }
    public enum Result { APPLIED, ALREADY_KNOWN, CONFLICT, UNMATCHED }
    /** @param next an operation that this outcome started (the automatic capture) */
    public record Applied(Result result, Optional<UUID> next) {}

    private static final Logger log = LoggerFactory.getLogger(OutcomeApplier.class);
    private final PaymentStore store;
    private final LedgerStore ledger;
    private final Ids ids;
    private final Clock clock;
    private final JsonMapper json;
    private final MeterRegistry meters;
    private final PaymentProperties props;

    public OutcomeApplier(PaymentStore store, LedgerStore ledger, Ids ids, Clock clock, JsonMapper json, MeterRegistry meters, PaymentProperties props) {
        this.store = store; this.ledger = ledger; this.ids = ids; this.clock = clock; this.json = json; this.meters = meters; this.props = props;
    }

    @Transactional
    public Applied apply(UUID operationId, Answer answer, Source source) {
        if (!(answer instanceof Answer.Succeeded) && !(answer instanceof Answer.Failed)) throw new IllegalArgumentException("not a certain answer: " + answer);
        Optional<Operation> found = store.operation(operationId);
        if (found.isEmpty()) return done(Result.UNMATCHED, source, null);
        Payment p = store.lock(found.get().paymentId()).orElseThrow();
        Operation op = store.operation(operationId).orElseThrow();              // again, now that nobody else can change it

        boolean success = answer instanceof Answer.Succeeded;
        if (answer instanceof Answer.Succeeded s && s.amount() != op.amount()) {
            log.error("operation {} asked for {} but {} reports {}", op.id(), op.amount(), source, s.amount());
            return done(Result.CONFLICT, source, op);
        }
        if (!op.pending()) {
            boolean same = (op.status() == OurStatus.SUCCEEDED) == success;
            if (!same) log.error("operation {} is {} but {} says {}", op.id(), op.status(), source, answer);
            return done(same ? Result.ALREADY_KNOWN : Result.CONFLICT, source, op);
        }

        Instant now = clock.instant();
        PaymentState next = p.state().outcome(op.type(), op.amount(), success);
        String ref = answer instanceof Answer.Succeeded s ? s.providerRef() : null;
        String failure = answer instanceof Answer.Failed f ? f.code() : null;
        store.resolve(op.id(), success ? OurStatus.SUCCEEDED : OurStatus.FAILED, ref, failure, source.name(), now);

        if (success && op.type() == OperationType.CAPTURE) {
            var m = store.merchant(p.merchantId());
            Money amount = Money.of(op.amount(), op.currency());
            ledger.post(Bookkeeping.capture(op.id(), p.id(), p.merchantId(), amount, Bookkeeping.fee(amount, m.feeBps(), m.feeFixed())), now);
        } else if (success && op.type() == OperationType.REFUND) {
            ledger.post(Bookkeeping.refund(op.id(), p.id(), p.merchantId(), Money.of(op.amount(), op.currency())), now);
        }

        Optional<UUID> started = Optional.empty();
        if (success && op.type() == OperationType.AUTHORIZE && p.autoCapture()) {
            // Written here and not after the commit: if this process dies in between, recovery finds the capture and does it.
            next = next.request(OperationType.CAPTURE, op.amount());
            UUID capture = ids.next();
            store.insert(new Operation(capture, p.id(), p.merchantId(), OperationType.CAPTURE, op.amount(), op.currency(), OurStatus.PENDING, null, null, null, 0, null, now, null),
                    null, now.plus(props.recovery().firstAttemptAfter()));
            started = Optional.of(capture);
        }
        store.save(p.id(), next, op.type() == OperationType.AUTHORIZE ? ref : null, op.type() == OperationType.AUTHORIZE ? failure : null, now);
        publish(p, op, next, success, failure, now);
        done(Result.APPLIED, source, op);
        return new Applied(Result.APPLIED, started);
    }

    private void publish(Payment p, Operation op, PaymentState s, boolean success, String failure, Instant now) {
        String type = "payment." + switch (op.type()) {
            case AUTHORIZE -> success ? "authorized" : "declined";
            case CAPTURE -> success ? "captured" : "capture_failed";
            case VOID -> success ? "voided" : "void_failed";
            case REFUND -> success ? "refunded" : "refund_failed";
        };
        UUID event = ids.next();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", event);
        body.put("type", type);
        body.put("occurredAt", now);
        body.put("paymentId", p.id());
        body.put("merchantId", p.merchantId());
        body.put("orderId", p.orderRef());
        body.put("operationId", op.id());
        body.put("status", s.status());
        body.put("currency", p.currency());
        body.put("amount", s.amount());
        body.put("operationAmount", op.amount());
        body.put("captured", s.captured());
        body.put("refunded", s.refunded());
        if (failure != null) body.put("failureCode", failure);
        store.enqueue(event, p.id().toString(), type, json.writeValueAsString(body), now);
    }

    private Applied done(Result r, Source source, Operation op) {
        meters.counter("payment.outcomes", "result", r.name().toLowerCase(Locale.ROOT), "source", source.name().toLowerCase(Locale.ROOT), "operation", op == null ? "none" : op.type().name()).increment();
        return new Applied(r, Optional.empty());
    }
}
