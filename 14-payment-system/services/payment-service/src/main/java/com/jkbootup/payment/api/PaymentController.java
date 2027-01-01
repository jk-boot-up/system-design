package com.jkbootup.payment.api;

import com.jkbootup.payment.core.Money;
import com.jkbootup.payment.core.OperationType;
import com.jkbootup.payment.service.ApiException;
import com.jkbootup.payment.service.PaymentService;
import com.jkbootup.payment.service.PaymentService.NewPayment;
import com.jkbootup.payment.service.PaymentService.Outcome;
import com.jkbootup.payment.service.PayoutService;
import com.jkbootup.payment.service.WebhookService;
import com.jkbootup.payment.store.LedgerStore;
import com.jkbootup.payment.store.PaymentStore;
import com.jkbootup.payment.store.PaymentStore.Operation;
import com.jkbootup.payment.store.PaymentStore.Payment;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The merchant API and the provider's webhook. */
@RestController
@RequestMapping("/v1")
class PaymentController {
    record CreatePayment(String orderId, Long amount, String currency, String cardToken, String capture) {}
    record Amount(Long amount) {}
    record CreatePayout(Long amount, String currency) {}
    record OperationView(UUID id, String type, String status, long amount, String failureCode, int attempts, String resolvedBy, Instant createdAt) {}
    record PaymentView(UUID id, String orderId, String status, long amount, long captured, long refunded, long refundPending, String currency, String display, String declineCode,
                       Instant createdAt, List<OperationView> operations) {}
    record BalanceView(String currency, long amount, String display) {}

    static final Pattern KEY = Pattern.compile("[\\x21-\\x7e]{8,100}");
    static final Pattern TOKEN = Pattern.compile("tok_[A-Za-z0-9]{8,60}");
    private static final long MAX_AMOUNT = 10_000_000_00L;         // a typing mistake should not reach a card

    private final Access access;
    private final PaymentService payments;
    private final PayoutService payouts;
    private final WebhookService webhooks;
    private final PaymentStore store;
    private final LedgerStore ledger;

    PaymentController(Access access, PaymentService payments, PayoutService payouts, WebhookService webhooks, PaymentStore store, LedgerStore ledger) {
        this.access = access; this.payments = payments; this.payouts = payouts; this.webhooks = webhooks; this.store = store; this.ledger = ledger;
    }

    @PostMapping("/payments")
    ResponseEntity<PaymentView> create(HttpServletRequest http, @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody CreatePayment r) {
        var m = access.merchant(http);
        // A card number must never get further than this line: not into the database, not into a log, not into the error text.
        if (r.cardToken() == null || !TOKEN.matcher(r.cardToken()).matches()) throw invalid("cardToken must be a token from the provider's card field, never a card number");
        if (r.orderId() == null || r.orderId().isBlank() || r.orderId().length() > 100) throw invalid("orderId needs 1 to 100 characters");
        if (r.capture() != null && !r.capture().equals("automatic") && !r.capture().equals("manual")) throw invalid("capture is automatic or manual");
        Money amount = money(r.amount(), r.currency());
        return answer(payments.pay(m.id(), key(key), new NewPayment(r.orderId(), amount.minor(), amount.currency(), r.cardToken(), !"manual".equals(r.capture()))));
    }

    @GetMapping("/payments/{id}")
    PaymentView get(HttpServletRequest http, @PathVariable UUID id) { return view(payments.get(access.merchant(http).id(), id)); }

    @GetMapping("/payments")
    List<PaymentView> list(HttpServletRequest http, @RequestParam(required = false) UUID before, @RequestParam(defaultValue = "20") int limit) {
        return store.latest(access.merchant(http).id(), before, Math.clamp(limit, 1, 100)).stream().map(this::view).toList();
    }

    @PostMapping("/payments/{id}/capture")
    ResponseEntity<PaymentView> capture(HttpServletRequest http, @PathVariable UUID id, @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody(required = false) Amount a) {
        return answer(payments.operate(access.merchant(http).id(), id, OperationType.CAPTURE, a == null ? null : a.amount(), key(key)));
    }

    @PostMapping("/payments/{id}/void")
    ResponseEntity<PaymentView> cancel(HttpServletRequest http, @PathVariable UUID id, @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        return answer(payments.operate(access.merchant(http).id(), id, OperationType.VOID, null, key(key)));
    }

    @PostMapping("/payments/{id}/refunds")
    ResponseEntity<PaymentView> refund(HttpServletRequest http, @PathVariable UUID id, @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody(required = false) Amount a) {
        return answer(payments.operate(access.merchant(http).id(), id, OperationType.REFUND, a == null ? null : a.amount(), key(key)));
    }

    @GetMapping("/payments/{id}/ledger")
    List<LedgerStore.Entry> entries(HttpServletRequest http, @PathVariable UUID id) { return ledger.entries(payments.get(access.merchant(http).id(), id).id()); }

    /** What we owe the merchant, so the sign is turned round: a credit in our books is a plus for them. */
    @GetMapping("/balance")
    List<BalanceView> balance(HttpServletRequest http) {
        return ledger.merchantBalances(access.merchant(http).id()).stream().map(b -> new BalanceView(b.currency(), -b.amount(), Money.of(-b.amount(), b.currency()).display())).toList();
    }

    @PostMapping("/payouts")
    ResponseEntity<PayoutService.Payout> payout(HttpServletRequest http, @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody CreatePayout r) {
        var p = payouts.pay(access.merchant(http).id(), money(r.amount(), r.currency()), key(key));
        return ResponseEntity.status(p.replayed() ? 200 : 201).body(p);
    }

    /** Signed by the provider. 200 means "stored and done"; anything else makes the provider deliver again. */
    @PostMapping("/webhooks/provider")
    Map<String, String> webhook(@RequestHeader(name = "Provider-Signature", required = false) String signature, @RequestBody String body) {
        if (body.length() > 65_536) throw new ApiException(413, "too_large", "an event has at most 64 KiB");
        return Map.of("outcome", webhooks.receive(signature, body));
    }

    /** 201 done, 202 still waiting for the provider, 200 this key was used before. */
    private ResponseEntity<PaymentView> answer(Outcome o) {
        // The status counts too: a webhook can answer the authorization while the capture that follows from it is still on its way.
        boolean waiting = o.operation().pending() || o.payment().state().status().name().endsWith("ING");
        var b = ResponseEntity.status(waiting ? 202 : o.replayed() ? 200 : 201).location(URI.create("/v1/payments/" + o.payment().id()));
        if (waiting) b.header("Retry-After", "2");
        if (o.replayed()) b.header("Idempotent-Replay", "true");
        return b.body(view(o.payment()));
    }

    private PaymentView view(Payment p) {
        var s = p.state();
        return new PaymentView(p.id(), p.orderRef(), s.status().name(), s.amount(), s.captured(), s.refunded(), s.refundPending(), p.currency(), Money.of(s.amount(), p.currency()).display(), p.declineCode(),
                p.createdAt(), store.operations(p.id()).stream().map(PaymentController::view).toList());
    }
    private static OperationView view(Operation o) {
        return new OperationView(o.id(), o.type().name(), o.status().name(), o.amount(), o.failureCode(), o.attempts(), o.resolvedBy(), o.createdAt());
    }

    private static String key(String k) {
        if (k == null || !KEY.matcher(k).matches()) throw new ApiException(400, "idempotency_key_needed", "send an Idempotency-Key header of 8 to 100 printable characters");
        return k;
    }
    private static Money money(Long amount, String currency) {
        if (amount == null || amount <= 0 || amount > MAX_AMOUNT) throw invalid("amount is a whole number in the smallest unit of the currency, 1 to " + MAX_AMOUNT);
        try { return Money.of(amount, currency == null ? "" : currency); } catch (IllegalArgumentException e) { throw invalid("currency must be an ISO 4217 code such as EUR"); }
    }
    private static ApiException invalid(String message) { return new ApiException(422, "invalid_request", message); }
}
