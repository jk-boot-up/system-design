package com.jkbootup.payment.core;

import static com.jkbootup.payment.core.PaymentStatus.*;

/**
 * The payment state machine as a value: every method returns the next state or throws {@link Refused}. It knows nothing about databases
 * or providers, so every path can be walked by a test in microseconds. The caller holds the row lock while it applies the result.
 *
 * <p>There are two kinds of step. A <em>request</em> (a merchant asks for something) checks whether the wish is allowed and reserves what it
 * needs. An <em>outcome</em> (the provider told us what happened) is a fact and only accepts what a request has prepared.
 */
public record PaymentState(PaymentStatus status, long amount, long captured, long refunded, long refundPending) {

    /** The step is not allowed now. {@code code} is stable and goes to the caller. */
    public static final class Refused extends RuntimeException {
        private final String code;
        public Refused(String code, String message) { super(message); this.code = code; }
        public String code() { return code; }
    }

    public PaymentState {
        if (amount <= 0) throw new IllegalArgumentException("amount must be positive");
        if (captured < 0 || refunded < 0 || refundPending < 0) throw new IllegalArgumentException("negative total");
        if (captured > amount) throw new IllegalArgumentException("captured more than authorized");
        if (refunded + refundPending > captured) throw new IllegalArgumentException("refunded more than captured");
    }

    public static PaymentState requested(long amount) { return new PaymentState(AUTHORIZING, amount, 0, 0, 0); }

    public long refundable() { return captured - refunded - refundPending; }

    /** A merchant asks for an operation of this amount. */
    public PaymentState request(OperationType type, long value) {
        return switch (type) {
            case AUTHORIZE -> throw refused("a payment is authorized when it is created");
            case CAPTURE -> {
                if (status != AUTHORIZED) throw refused("only an AUTHORIZED payment can be captured");
                if (value <= 0 || value > amount) throw new Refused("amount_out_of_range", "capture between 1 and " + amount);
                yield with(CAPTURING);
            }
            case VOID -> {
                if (status != AUTHORIZED) throw refused("only an AUTHORIZED payment can be voided");
                yield with(VOIDING);
            }
            case REFUND -> {
                if (status != CAPTURED && status != PARTIALLY_REFUNDED) throw refused("only captured money can be refunded");
                if (value <= 0 || value > refundable()) throw new Refused("amount_out_of_range", "at most " + refundable() + " can still be refunded");
                // Reserved now, not when the provider answers: otherwise two refunds of the full amount would both pass the check above.
                yield new PaymentState(status, amount, captured, refunded, refundPending + value);
            }
        };
    }

    /** The provider's certain answer to an operation that was requested before. */
    public PaymentState outcome(OperationType type, long value, boolean succeeded) {
        return switch (type) {
            case AUTHORIZE -> { expect(AUTHORIZING, type); yield with(succeeded ? AUTHORIZED : DECLINED); }
            case CAPTURE -> {
                expect(CAPTURING, type);
                yield succeeded ? new PaymentState(CAPTURED, amount, value, refunded, refundPending) : with(AUTHORIZED);
            }
            case VOID -> { expect(VOIDING, type); yield with(succeeded ? VOIDED : AUTHORIZED); }
            case REFUND -> {
                if (refundPending < value) throw new IllegalStateException("no refund of " + value + " is pending");
                if (!succeeded) yield new PaymentState(status, amount, captured, refunded, refundPending - value);
                long total = refunded + value;
                yield new PaymentState(total == captured ? REFUNDED : PARTIALLY_REFUNDED, amount, captured, total, refundPending - value);
            }
        };
    }

    private void expect(PaymentStatus wanted, OperationType type) {
        if (status != wanted) throw new IllegalStateException(type + " outcome in state " + status);
    }

    private PaymentState with(PaymentStatus next) { return new PaymentState(next, amount, captured, refunded, refundPending); }
    private Refused refused(String why) { return new Refused("not_allowed_in_state", why + "; it is " + status); }
}
