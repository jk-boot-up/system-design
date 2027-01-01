package com.jkbootup.payment.core;

import static com.jkbootup.payment.core.OperationType.*;
import static com.jkbootup.payment.core.PaymentStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PaymentStateTest {
    private static PaymentState captured(long amount) {
        return PaymentState.requested(amount).outcome(AUTHORIZE, amount, true).request(CAPTURE, amount).outcome(CAPTURE, amount, true);
    }

    @Test void theMainPath() {
        PaymentState s = captured(5000);
        assertThat(s.status()).isEqualTo(CAPTURED);
        s = s.request(REFUND, 2000).outcome(REFUND, 2000, true);
        assertThat(s.status()).isEqualTo(PARTIALLY_REFUNDED);
        s = s.request(REFUND, 3000).outcome(REFUND, 3000, true);
        assertThat(s).isEqualTo(new PaymentState(REFUNDED, 5000, 5000, 5000, 0));
    }

    @Test void aDeclinedPaymentIsFinal() {
        PaymentState s = PaymentState.requested(100).outcome(AUTHORIZE, 100, false);
        assertThat(s.status()).isEqualTo(DECLINED);
        for (OperationType t : List.of(CAPTURE, VOID, REFUND)) assertThatThrownBy(() -> s.request(t, 100)).isInstanceOf(PaymentState.Refused.class);
    }

    @Test void nothingElseMayStartWhileACaptureHasNoAnswer() {
        PaymentState s = PaymentState.requested(100).outcome(AUTHORIZE, 100, true).request(CAPTURE, 100);
        assertThatThrownBy(() -> s.request(VOID, 100)).isInstanceOf(PaymentState.Refused.class).hasMessageContaining("CAPTURING");
        assertThatThrownBy(() -> s.request(CAPTURE, 100)).isInstanceOf(PaymentState.Refused.class);
    }

    @Test void aFailedCaptureOrVoidGoesBackToAuthorized() {
        PaymentState a = PaymentState.requested(100).outcome(AUTHORIZE, 100, true);
        assertThat(a.request(CAPTURE, 60).outcome(CAPTURE, 60, false)).isEqualTo(a);
        assertThat(a.request(VOID, 100).outcome(VOID, 100, false)).isEqualTo(a);
    }

    @Test void aPendingRefundIsReservedSoThatTwoFullRefundsCannotBothPass() {
        PaymentState s = captured(1000).request(REFUND, 1000);
        assertThat(s.refundable()).isZero();
        assertThatThrownBy(() -> s.request(REFUND, 1)).isInstanceOf(PaymentState.Refused.class).extracting("code").isEqualTo("amount_out_of_range");
        assertThat(s.outcome(REFUND, 1000, false).refundable()).isEqualTo(1000);
    }

    @Test void onlyTheCapturedPartCanBeRefunded() {
        PaymentState s = PaymentState.requested(1000).outcome(AUTHORIZE, 1000, true).request(CAPTURE, 400).outcome(CAPTURE, 400, true);
        assertThatThrownBy(() -> s.request(REFUND, 401)).isInstanceOf(PaymentState.Refused.class);
        assertThat(s.request(REFUND, 400).outcome(REFUND, 400, true).status()).isEqualTo(REFUNDED);
    }

    /** 20,000 random lives. Whatever is asked and answered, in any order, the money in the state stays possible. */
    @Test void noOrderOfRequestsAndAnswersBreaksTheTotals() {
        Random random = new Random(42);
        for (int life = 0; life < 20_000; life++) {
            long amount = 1 + random.nextInt(500);
            PaymentState s = PaymentState.requested(amount).outcome(AUTHORIZE, amount, random.nextInt(10) > 0);
            record Open(OperationType type, long value) {}
            List<Open> open = new ArrayList<>();
            long refundedByHand = 0;
            for (int i = 0; i < 12; i++) {
                if (!open.isEmpty() && random.nextBoolean()) {
                    Open o = open.remove(random.nextInt(open.size()));
                    boolean ok = random.nextInt(4) > 0;
                    s = s.outcome(o.type(), o.value(), ok);
                    if (ok && o.type() == REFUND) refundedByHand += o.value();
                } else {
                    Open o = new Open(List.of(CAPTURE, VOID, REFUND).get(random.nextInt(3)), 1 + random.nextInt(500));
                    try { s = s.request(o.type(), o.value()); open.add(o); } catch (PaymentState.Refused e) { /* a refusal changes nothing */ }
                }
                assertThat(s.captured()).isBetween(0L, amount);
                assertThat(s.refunded()).isEqualTo(refundedByHand).isLessThanOrEqualTo(s.captured());
                assertThat(s.refundable()).isGreaterThanOrEqualTo(0);
            }
        }
    }
}
