package com.jkbootup.booking.core;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Test double with the idempotency a real provider has: token {@code pay_declined} is declined, {@code pay_slow} is approved, anything starting with {@code pay_} is approved. */
public class SimulatedPayments implements PaymentGateway {
    private final Map<String, Result> done = new ConcurrentHashMap<>();
    public final java.util.Set<String> refunded = ConcurrentHashMap.newKeySet();

    @Override
    public void refund(String reference) { refunded.add(reference); }

    @Override
    public Result charge(String idempotencyKey, long amountCents, String paymentToken) {
        return done.computeIfAbsent(idempotencyKey, k -> {
            if (paymentToken == null || !paymentToken.startsWith("pay_")) return new Result(false, null, "invalid payment token");
            if (paymentToken.equals("pay_declined")) return new Result(false, null, "card declined");
            return new Result(true, "ch_" + k.substring(0, Math.min(12, k.length())), null);
        });
    }
}
