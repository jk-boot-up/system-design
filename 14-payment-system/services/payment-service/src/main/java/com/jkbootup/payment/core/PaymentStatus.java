package com.jkbootup.payment.core;

/** The states ending in -ING mean "asked the provider, no certain answer yet". They are real states, not a spinner: a payment can stay there for hours. */
public enum PaymentStatus {
    AUTHORIZING, AUTHORIZED, DECLINED, CAPTURING, CAPTURED, VOIDING, VOIDED, PARTIALLY_REFUNDED, REFUNDED
}
