package com.jkbootup.hotel.payments;

/** What the reservation code needs from a payment provider. */
public interface Payments {
    enum Outcome {
        APPROVED, DECLINED,
        /** This key was closed before any money moved. */
        VOIDED,
        /** No answer. The money may or may not have moved: only the provider knows. */
        UNKNOWN
    }

    record Result(Outcome outcome, String reference) {
        public static final Result UNKNOWN = new Result(Outcome.UNKNOWN, null);
    }

    /** Safe to repeat with the same key. */
    Result charge(String key, long amountCents, String currency, String token);

    /** Closes the key if it was never charged, otherwise says what happened. After this call the outcome of the key can no longer change. */
    Result settle(String key);

    /** @return true when the provider confirmed the refund; safe to repeat */
    boolean refund(String key, long cents);
}
