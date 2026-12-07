package com.jkbootup.booking.core;

/** The payment provider. The idempotency key is the hold id, so a retried charge never charges twice. */
public interface PaymentGateway {
    record Result(boolean approved, String reference, String reason) {}

    Result charge(String idempotencyKey, long amountCents, String paymentToken);

    /** Gives the money back when a payment succeeded but the seats could not be given (for example the hold was lost meanwhile). */
    void refund(String reference);
}
