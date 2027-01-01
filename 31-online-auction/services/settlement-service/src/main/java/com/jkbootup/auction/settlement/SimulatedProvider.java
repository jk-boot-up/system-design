package com.jkbootup.auction.settlement;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Behaves like a payment provider that honours idempotency keys. No money moves and no card data exists here. Payers whose name
 * begins with "declined-" are refused, so that the unhappy path can be tried by hand.
 */
final class SimulatedProvider implements PaymentProvider {
    private final JdbcClient jdbc;

    SimulatedProvider(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override public Answer charge(String key, String payer, long amount) {
        if (payer.startsWith("declined-")) return new Declined("card refused");
        jdbc.sql("INSERT INTO simulated_provider_charge (idempotency_key, charge_id, payer, amount) VALUES (?, 'ch_' || replace(gen_random_uuid()::text, '-', ''), ?, ?) ON CONFLICT DO NOTHING")
            .params(key, payer, amount).update();
        return new Charged(jdbc.sql("SELECT charge_id FROM simulated_provider_charge WHERE idempotency_key = ?").param(key).query(String.class).single());
    }
}
