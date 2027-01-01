package com.jkbootup.payment.service;

import static com.jkbootup.payment.core.OperationType.*;
import static com.jkbootup.payment.core.PaymentStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.payment.core.PaymentState;
import com.jkbootup.payment.core.PaymentStatus;
import com.jkbootup.payment.core.Reconciler.OurStatus;
import com.jkbootup.payment.provider.ProviderGateway.Answer;
import com.jkbootup.payment.service.OutcomeApplier.Result;
import com.jkbootup.payment.service.OutcomeApplier.Source;
import com.jkbootup.payment.service.PaymentService.NewPayment;
import com.jkbootup.payment.service.PaymentService.Outcome;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The life of a payment: idempotency, answers that do not come, crashes between two steps, webhooks in every order. */
@Tag("containers")
class PaymentIT extends ContainerTest {

    private PaymentStatus status(Shop s, UUID id) { return payments.get(s.id(), id).state().status(); }

    @Test void aPaymentIsAuthorizedCapturedAndBooked() {
        Shop s = shop();
        Outcome o = pay(s, 10_000);
        assertThat(o.payment().state()).isEqualTo(new PaymentState(CAPTURED, 10_000, 10_000, 0, 0));
        assertThat(ledger.entries(o.payment().id())).extracting(e -> e.account().split(":")[0], e -> e.amount())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("provider_receivable", 10_000L), org.assertj.core.groups.Tuple.tuple("fee_revenue", -320L), org.assertj.core.groups.Tuple.tuple("merchant_payable", -9_680L));
        assertThat(owed(s)).isEqualTo(9_680);
        assertThat(events(o.payment().id())).containsExactly("payment.authorized", "payment.captured");
    }

    @Test void theSameKeyTwiceIsOnePayment() {
        Shop s = shop();
        String key = key();
        NewPayment n = new NewPayment("order", 500, "EUR", token(), true);
        Outcome a = payments.pay(s.id(), key, n), b = payments.pay(s.id(), key, n);
        assertThat(b.replayed()).isTrue();
        assertThat(b.payment().id()).isEqualTo(a.payment().id());
        assertThat(provider.calls(a.operation().id())).isEqualTo(1);
    }

    @Test void fortyPressesAtOnceAreOnePayment() throws Exception {
        Shop s = shop();
        String key = key();
        NewPayment n = new NewPayment("order", 500, "EUR", token(), true);
        var ids = together(40, _ -> () -> payments.pay(s.id(), key, n).payment().id());
        assertThat(ids.stream().distinct()).hasSize(1);
        assertThat(db.sql("SELECT count(*) FROM payment WHERE merchant_id = ?").param(s.id()).query(Long.class).single()).isEqualTo(1);
        assertThat(journals((UUID) ids.getFirst())).isEqualTo(1);
    }

    @Test void aKeyUsedForSomethingElseIsRefused() {
        Shop s = shop();
        String key = key(), token = token();
        Outcome a = payments.pay(s.id(), key, new NewPayment("order", 500, "EUR", token, true));
        assertThatThrownBy(() -> payments.pay(s.id(), key, new NewPayment("order", 501, "EUR", token, true))).extracting("code").isEqualTo("idempotency_key_reused");
        assertThatThrownBy(() -> payments.operate(s.id(), a.payment().id(), REFUND, 100L, key)).extracting("code").isEqualTo("idempotency_key_reused");
        assertThat(payments.pay(shop().id(), key, new NewPayment("order", 501, "EUR", token, true)).replayed()).as("keys belong to one merchant").isFalse();
    }

    @Test void aTimeoutIsNotAFailureAndRecoveryFindsTheTruth() {
        Shop s = shop();
        String token = token();
        // The provider does it and the answer is lost, once for each operation.
        provider.scripts.put(token, c -> { boolean again = provider.done.containsKey(c.operationId()); Answer a = provider.perform(c); return again ? a : new Answer.Unknown("timeout"); });
        Outcome o = payments.pay(s.id(), key(), new NewPayment("order", 700, "EUR", token, true));
        assertThat(o.operation().pending()).isTrue();
        assertThat(o.payment().state().status()).isEqualTo(AUTHORIZING);
        clock.advance(Duration.ofSeconds(6));
        recovery.once();
        assertThat(status(s, o.payment().id())).as("authorized now, and the answer about the capture is lost as well").isEqualTo(CAPTURING);
        clock.advance(Duration.ofSeconds(6));
        recovery.once();
        assertThat(status(s, o.payment().id())).isEqualTo(CAPTURED);
        assertThat(store.operations(o.payment().id())).allSatisfy(x -> assertThat(provider.calls(x.id())).isEqualTo(2));
        assertThat(journals(o.payment().id())).isEqualTo(1);
    }

    @Test void theProcessDiesBeforeItAsksTheProvider() {
        Shop s = shop();
        String key = key();
        NewPayment n = new NewPayment("order", 700, "EUR", token(), true);
        var begun = payments.beginPayment(s.id(), key, n);                         // ... and here the power goes
        assertThat(payments.pay(s.id(), key, n).operation().pending()).as("the shopper tries again meanwhile").isTrue();
        assertThat(provider.calls(begun.operationId())).isZero();
        clock.advance(Duration.ofSeconds(6));
        recovery.once();
        assertThat(payments.pay(s.id(), key, n).payment().state().status()).isEqualTo(CAPTURED);
    }

    @Test void theProcessDiesBetweenAuthorizationAndCapture() {
        Shop s = shop();
        var begun = payments.beginPayment(s.id(), key(), new NewPayment("order", 700, "EUR", token(), true));
        var op = store.operation(begun.operationId()).orElseThrow();
        applier.apply(op.id(), yes(op), Source.API);                               // the capture is written down, nobody has asked for it
        assertThat(status(s, op.paymentId())).isEqualTo(CAPTURING);
        clock.advance(Duration.ofSeconds(6));
        recovery.once();
        assertThat(status(s, op.paymentId())).isEqualTo(CAPTURED);
    }

    @Test void fourRecoveryWorkersShareTheWorkAndDoNothingTwice() throws Exception {
        Shop s = shop();
        List<UUID> operations = new ArrayList<>();
        for (int i = 0; i < 60; i++) operations.add(payments.beginPayment(s.id(), key(), new NewPayment("order", 100, "EUR", token(), true)).operationId());
        clock.advance(Duration.ofSeconds(6));
        together(4, _ -> () -> { while (recovery.once() > 0) { } return null; });
        assertThat(operations).allSatisfy(o -> assertThat(provider.calls(o)).isEqualTo(1));
        assertThat(db.sql("SELECT count(*) FROM payment WHERE merchant_id = ? AND status = 'CAPTURED'").param(s.id()).query(Long.class).single()).isEqualTo(60);
        assertThat(owed(s)).isEqualTo(60 * (100 - 33));
    }

    @Test void afterTheLastAttemptItIsParkedAndNeverCalledFailed() {
        Shop s = shop();
        String token = token();
        provider.scripts.put(token, _ -> new Answer.Unknown("http_503"));
        Outcome o = payments.operate(s.id(), refundable(s, token), REFUND, 200L, key());
        for (int i = 0; i < 5; i++) { clock.advance(Duration.ofMinutes(15)); recovery.once(); }
        var op = store.operation(o.operation().id()).orElseThrow();
        assertThat(op.status()).isEqualTo(OurStatus.PENDING);
        assertThat(op.attempts()).isEqualTo(3);
        assertThat(op.nextAttemptAt()).isNull();
        assertThat(deliver(event("refund.succeeded", op, 200))).as("a webhook can still finish it").isEqualTo("APPLIED");
        assertThat(status(s, op.paymentId())).isEqualTo(PARTIALLY_REFUNDED);
    }
    private UUID refundable(Shop s, String token) {
        var script = provider.scripts.remove(token);
        UUID id = payments.pay(s.id(), key(), new NewPayment("order", 1_000, "EUR", token, true)).payment().id();
        provider.scripts.put(token, script);
        return id;
    }

    @Test void anOldAuthorizationIsLookedUpAndNotStartedLate() {
        Shop s = shop();
        UUID never = payments.beginPayment(s.id(), key(), new NewPayment("order", 700, "EUR", token(), true)).operationId();
        UUID happened = payments.beginPayment(s.id(), key(), new NewPayment("order", 700, "EUR", token(), true)).operationId();
        provider.done.put(happened, new Answer.Succeeded("ch_x", 700));
        clock.advance(Duration.ofMinutes(6));
        recovery.once();
        var a = store.operation(never).orElseThrow();
        assertThat(a.failureCode()).isEqualTo("authorization_expired");
        assertThat(status(s, a.paymentId())).isEqualTo(DECLINED);
        assertThat(provider.calls(never)).isZero();
        assertThat(status(s, store.operation(happened).orElseThrow().paymentId())).isEqualTo(CAPTURED);
    }

    @Test void twentyFullRefundsAtOnceGiveTheMoneyBackOnce() throws Exception {
        Shop s = shop(0, 0);
        UUID id = pay(s, 1_000).payment().id();
        var results = together(20, _ -> () -> payments.operate(s.id(), id, REFUND, 1_000L, key()));
        assertThat(results.stream().filter(Outcome.class::isInstance)).hasSize(1);
        assertThat(results.stream().filter(PaymentState.Refused.class::isInstance)).hasSize(19);
        assertThat(payments.get(s.id(), id).state()).isEqualTo(new PaymentState(REFUNDED, 1_000, 1_000, 1_000, 0));
        assertThat(owed(s)).isZero();
    }

    @Test void theSameRefundTwiceAtOnceGetsTheSameAnswerAndNotWrongState() throws Exception {
        Shop s = shop();
        UUID id = pay(s, 1_000).payment().id();
        String key = key();
        var results = together(10, _ -> () -> payments.operate(s.id(), id, REFUND, 1_000L, key).operation().id());
        assertThat(results.stream().distinct()).hasSize(1);
    }

    @Test void captureAndVoidAtOnceHaveOneWinner() throws Exception {
        Shop s = shop();
        for (int round = 0; round < 10; round++) {
            UUID id = authorize(s, 1_000).payment().id();
            var results = together(2, i -> () -> payments.operate(s.id(), id, i == 0 ? CAPTURE : VOID, null, key()));
            assertThat(results.stream().filter(Outcome.class::isInstance)).hasSize(1);
            assertThat(status(s, id)).isIn(CAPTURED, VOIDED);
            assertThat(journals(id)).isEqualTo(status(s, id) == CAPTURED ? 1 : 0);
        }
    }

    @Test void aFailedRefundReleasesItsReservation() {
        Shop s = shop();
        String token = token();
        provider.scripts.put(token, c -> c.type() == REFUND ? new Answer.Failed("refund_refused_by_bank") : provider.perform(c));
        UUID id = payments.pay(s.id(), key(), new NewPayment("order", 1_000, "EUR", token, true)).payment().id();
        long before = owed(s);
        Outcome o = payments.operate(s.id(), id, REFUND, 400L, key());
        assertThat(o.payment().state()).isEqualTo(new PaymentState(CAPTURED, 1_000, 1_000, 0, 0));
        assertThat(owed(s)).isEqualTo(before);
    }

    // ---- webhooks
    @Test void webhooksInReverseOrderAndThreeTimesEachChangeNothingTwice() {
        Shop s = shop();
        UUID id = pay(s, 1_000).payment().id();
        var ops = store.operations(id);
        String authorized = event("authorization.succeeded", ops.get(0), 1_000), captured = event("capture.succeeded", ops.get(1), 1_000);
        assertThat(List.of(deliver(captured), deliver(captured), deliver(captured), deliver(authorized), deliver(authorized))).containsExactly("ALREADY_KNOWN", "DUPLICATE", "DUPLICATE", "ALREADY_KNOWN", "DUPLICATE");
        assertThat(status(s, id)).as("the late authorization event does not turn the clock back").isEqualTo(CAPTURED);
        assertThat(journals(id)).isEqualTo(1);
    }

    @Test void answerRecoveryAndSixteenWebhooksAtTheSameMoment() throws Exception {
        Shop s = shop(0, 0);
        UUID id = authorize(s, 1_000).payment().id();
        var capture = store.operation(payments.begin(s.id(), id, CAPTURE, 1_000L, key()).operationId()).orElseThrow();
        String event = event("capture.succeeded", capture, 1_000);
        var results = together(18, i -> () -> i < 2 ? applier.apply(capture.id(), yes(capture), i == 0 ? Source.API : Source.RECOVERY).result().name() : deliver(event));
        assertThat(results.stream().filter("APPLIED"::equals)).hasSize(1);
        assertThat(results).allMatch(r -> List.of("APPLIED", "ALREADY_KNOWN", "DUPLICATE").contains(String.valueOf(r)));
        assertThat(owed(s)).isEqualTo(1_000);
    }

    @Test void eventsThatContradictUsAreKeptAndChangeNothing() {
        Shop s = shop();
        UUID id = pay(s, 1_000).payment().id();
        assertThat(deliver(event("capture.failed", last(id), 1_000))).isEqualTo("CONFLICT");
        UUID other = authorize(s, 1_000).payment().id();
        var capture = store.operation(payments.begin(s.id(), other, CAPTURE, 1_000L, key()).operationId()).orElseThrow();
        assertThat(deliver(event("capture.succeeded", capture, 999))).as("wrong amount").isEqualTo("CONFLICT");
        assertThat(status(s, id)).isEqualTo(CAPTURED);
        assertThat(status(s, other)).isEqualTo(CAPTURING);
        assertThat(deliver("{\"id\":\"evt_" + key() + "\",\"type\":\"capture.succeeded\",\"operationKey\":\"" + UUID.randomUUID() + "\",\"amount\":5}")).isEqualTo("UNMATCHED");
        assertThat(deliver("{\"id\":\"evt_" + key() + "\",\"type\":\"dispute.opened\"}")).isEqualTo("UNMATCHED");
    }

    @Test void aWebhookThatAuthorizesAlsoGetsTheCaptureDone() throws Exception {
        Shop s = shop();
        var op = store.operation(payments.beginPayment(s.id(), key(), new NewPayment("order", 700, "EUR", token(), true)).operationId()).orElseThrow();
        assertThat(deliver(event("authorization.succeeded", op, 700))).isEqualTo("APPLIED");
        for (int i = 0; i < 200 && status(s, op.paymentId()) != CAPTURED; i++) Thread.sleep(20);
        assertThat(status(s, op.paymentId())).isEqualTo(CAPTURED);
    }

    @Test void whenBookkeepingFailsTheWebhookIsNotRememberedEither() {
        Shop s = shop();
        UUID id = authorize(s, 1_000).payment().id();
        var capture = store.operation(payments.begin(s.id(), id, CAPTURE, 1_000L, key()).operationId()).orElseThrow();
        String event = event("capture.succeeded", capture, 1_000);
        db.sql("ALTER TABLE outbox RENAME TO outbox_away").update();
        try { assertThatThrownBy(() -> deliver(event)).isInstanceOf(org.springframework.dao.DataAccessException.class); }
        finally { db.sql("ALTER TABLE outbox_away RENAME TO outbox").update(); }
        assertThat(status(s, id)).isEqualTo(CAPTURING);
        assertThat(journals(id)).isZero();
        assertThat(deliver(event)).as("the next delivery is not taken for a repeat").isEqualTo("APPLIED");
        assertThat(applier.apply(capture.id(), yes(capture), Source.RECOVERY).result()).isEqualTo(Result.ALREADY_KNOWN);
    }

    // ---- over HTTP
    @Test void theApiSaysWhatHappened() throws Exception {
        Shop s = shop();
        String body = "{\"orderId\":\"A-1\",\"amount\":1250,\"currency\":\"EUR\",\"cardToken\":\"" + token() + "\"}", key = key();
        var created = call("POST", "/v1/payments", s.key(), body, "Idempotency-Key", key);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.body()).contains("\"status\":\"CAPTURED\"", "\"display\":\"12.50 EUR\"");
        var again = call("POST", "/v1/payments", s.key(), body, "Idempotency-Key", key);
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(again.headers().firstValue("Idempotent-Replay")).contains("true");
        String path = created.headers().firstValue("Location").orElseThrow();
        assertThat(call("GET", path, shop().key(), null).statusCode()).as("another merchant cannot see it").isEqualTo(404);
        assertThat(call("GET", path + "/ledger", s.key(), null).body()).contains("provider_receivable:EUR");
        assertThat(call("POST", path + "/void", s.key(), null, "Idempotency-Key", key()).statusCode()).isEqualTo(409);
        assertThat(call("POST", path + "/refunds", s.key(), "{\"amount\":1251}", "Idempotency-Key", key()).body()).contains("amount_out_of_range");
        assertThat(call("GET", "/v1/balance", s.key(), null).body()).contains("\"amount\":1184");
    }

    @Test void aCardNumberGetsNoFurtherThanTheDoor() throws Exception {
        Shop s = shop();
        String body = "{\"orderId\":\"A-1\",\"amount\":1250,\"currency\":\"EUR\",\"cardToken\":\"4242424242424242\"}";
        var r = call("POST", "/v1/payments", s.key(), body, "Idempotency-Key", key());
        assertThat(r.statusCode()).isEqualTo(422);
        assertThat(r.body()).doesNotContain("4242");
        var unknownField = call("POST", "/v1/payments", s.key(), "{\"cardNumber\":\"4242424242424242\"}", "Idempotency-Key", key());
        assertThat(unknownField.statusCode()).isEqualTo(400);
        assertThat(unknownField.body()).doesNotContain("4242").contains("unreadable_body");
    }

    @Test void badRequestsAndStrangersAreRefusedWithAProblemDocument() throws Exception {
        Shop s = shop();
        String good = "{\"orderId\":\"A-1\",\"amount\":1250,\"currency\":\"EUR\",\"cardToken\":\"" + token() + "\"}";
        assertThat(call("POST", "/v1/payments", null, good, "Idempotency-Key", key()).statusCode()).isEqualTo(401);
        assertThat(call("POST", "/v1/payments", s.key(), good).body()).contains("idempotency_key_needed");
        for (String bad : new String[] {good.replace("1250", "0"), good.replace("1250", "-5"), good.replace("EUR", "XYZW"), good.replace("A-1", "")}) {
            var r = call("POST", "/v1/payments", s.key(), bad, "Idempotency-Key", key());
            assertThat(r.statusCode()).isEqualTo(422);
            assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        }
        assertThat(call("GET", "/v1/operator/audit", s.key(), null).statusCode()).as("a merchant is not an operator").isEqualTo(401);
        assertThat(call("POST", "/v1/webhooks/provider", null, "{\"id\":\"evt_1\",\"type\":\"x\"}", "Provider-Signature", "t=1,v1=00").statusCode()).isEqualTo(401);
        assertThat(call("GET", "/actuator/prometheus", null, null).body()).contains("payment_operations_pending");
    }
}
