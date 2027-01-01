package com.jkbootup.payment.service;

import com.jkbootup.payment.PaymentProperties;
import com.jkbootup.payment.core.Fingerprint;
import com.jkbootup.payment.core.Ids;
import com.jkbootup.payment.core.OperationType;
import com.jkbootup.payment.core.PaymentState;
import com.jkbootup.payment.core.Reconciler.OurStatus;
import com.jkbootup.payment.provider.ProviderGateway;
import com.jkbootup.payment.provider.ProviderGateway.Answer;
import com.jkbootup.payment.service.OutcomeApplier.Source;
import com.jkbootup.payment.store.PaymentStore;
import com.jkbootup.payment.store.PaymentStore.Operation;
import com.jkbootup.payment.store.PaymentStore.Payment;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What merchants can ask for. Every request has the same three parts: write down the intention and commit; ask the provider with no transaction and no
 * database connection held; write down the answer. If the answer does not come, the intention is still there for recovery.
 */
@Service
public class PaymentService {
    /** @param replayed the key was used before; this is the state of the operation it started */
    public record Outcome(Payment payment, Operation operation, boolean replayed) {}
    public record NewPayment(String orderRef, long amount, String currency, String cardToken, boolean autoCapture) {}

    private final PaymentStore store;
    private final ProviderGateway provider;
    private final OutcomeApplier applier;
    private final TransactionTemplate tx;
    private final Ids ids;
    private final Clock clock;
    private final PaymentProperties props;

    public PaymentService(PaymentStore store, ProviderGateway provider, OutcomeApplier applier, TransactionTemplate tx, Ids ids, Clock clock, PaymentProperties props) {
        this.store = store; this.provider = provider; this.applier = applier; this.tx = tx; this.ids = ids; this.clock = clock; this.props = props;
    }

    public Outcome pay(UUID merchant, String key, NewPayment n) { return finish(merchant, beginPayment(merchant, key, n)); }

    public Outcome operate(UUID merchant, UUID payment, OperationType type, Long amount, String key) { return finish(merchant, begin(merchant, payment, type, amount, key)); }

    /** A stored intention, or the one an earlier request with the same key has stored. */
    public record Begun(UUID operationId, boolean replayed) {}

    public Begun beginPayment(UUID merchant, String key, NewPayment n) {
        byte[] hash = Fingerprint.of("pay", n.orderRef(), n.amount(), n.currency(), n.cardToken(), n.autoCapture());
        Optional<Begun> before = replay(merchant, key, hash);
        if (before.isPresent()) return before.get();
        Instant now = clock.instant();
        UUID operation = ids.next();
        boolean ours = Boolean.TRUE.equals(tx.execute(t -> {
            Payment p = new Payment(ids.next(), merchant, n.orderRef(), n.currency(), n.cardToken(), n.autoCapture(), PaymentState.requested(n.amount()), null, null, now, now);
            store.insert(p);
            if (store.insert(intention(operation, p, OperationType.AUTHORIZE, n.amount(), hash, now), key, firstAttempt(now))) return true;
            t.setRollbackOnly();                                    // a request with the same key was a moment faster: drop our payment, use that one
            return false;
        }));
        return ours ? new Begun(operation, false) : replay(merchant, key, hash).orElseThrow();
    }

    /** @param amount null for "all of it": the authorized amount, or what is still refundable */
    public Begun begin(UUID merchant, UUID payment, OperationType type, Long amount, String key) {
        byte[] hash = Fingerprint.of(type, payment, amount);
        Optional<Begun> before = replay(merchant, key, hash);
        if (before.isPresent()) return before.get();
        Instant now = clock.instant();
        Begun begun = tx.execute(t -> {
            Payment p = store.lock(payment).filter(x -> x.merchantId().equals(merchant)).orElseThrow(PaymentService::notFound);
            // Under the lock, look again. The same request may have been here a moment ago, and it must get its answer and not "wrong state".
            Optional<Begun> earlier = replay(merchant, key, hash);
            if (earlier.isPresent()) return earlier.get();
            long value = amount != null ? amount : type == OperationType.REFUND ? p.state().refundable() : p.state().amount();
            PaymentState next = p.state().request(type, value);
            UUID operation = ids.next();
            if (!store.insert(intention(operation, p, type, value, hash, now), key, firstAttempt(now))) {
                t.setRollbackOnly();                                // the key belongs to another payment
                return null;
            }
            store.save(p.id(), next, null, null, now);
            return new Begun(operation, false);
        });
        return begun != null ? begun : replay(merchant, key, hash).orElseThrow();
    }

    /** Asks the provider until the operation, and a capture that follows from it, has an answer or an Unknown. */
    public void drive(UUID operationId, Source source) {
        Optional<UUID> todo = Optional.of(operationId);
        while (todo.isPresent()) {
            Operation op = store.operation(todo.get()).orElseThrow();
            if (!op.pending()) return;
            Answer answer = ask(op);
            if (answer instanceof Answer.Unknown) return;
            todo = applier.apply(op.id(), answer, source).next();
        }
    }

    Answer ask(Operation op) {
        Payment p = store.find(op.merchantId(), op.paymentId()).orElseThrow();
        boolean stale = op.type() == OperationType.AUTHORIZE && op.createdAt().plus(props.recovery().authorizationExpires()).isBefore(clock.instant());
        if (stale) {
            // The shopper left minutes ago. Find out what happened, but do not reserve money on a card for a checkout nobody is looking at.
            Answer a = provider.lookup(op.id());
            return a instanceof Answer.NeverSeen ? new Answer.Failed("authorization_expired") : a;
        }
        return provider.execute(new ProviderGateway.Command(op.id(), op.type(), op.amount(), op.currency(), p.cardToken(), p.chargeRef()));
    }

    public Payment get(UUID merchant, UUID id) { return store.find(merchant, id).orElseThrow(PaymentService::notFound); }

    private Outcome finish(UUID merchant, Begun b) {
        if (!b.replayed()) drive(b.operationId(), Source.API);      // a replay never calls the provider: the request before it, or recovery, does
        Operation op = store.operation(b.operationId()).orElseThrow();
        return new Outcome(get(merchant, op.paymentId()), op, b.replayed());
    }

    private Optional<Begun> replay(UUID merchant, String key, byte[] hash) {
        return store.byKey(merchant, key).map(o -> {
            if (!MessageDigest.isEqual(o.requestHash(), hash)) throw new ApiException(422, "idempotency_key_reused", "this Idempotency-Key was used for a different request");
            return new Begun(o.id(), true);
        });
    }

    private Instant firstAttempt(Instant now) { return now.plus(props.recovery().firstAttemptAfter()); }

    private static Operation intention(UUID id, Payment p, OperationType type, long amount, byte[] hash, Instant now) {
        return new Operation(id, p.id(), p.merchantId(), type, amount, p.currency(), OurStatus.PENDING, hash, null, null, 0, null, now, null);
    }

    private static ApiException notFound() { return new ApiException(404, "payment_not_found", "no such payment"); }
}
