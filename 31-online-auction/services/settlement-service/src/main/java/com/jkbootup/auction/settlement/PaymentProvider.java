package com.jkbootup.auction.settlement;

/** The company that moves the money. */
public interface PaymentProvider {
    sealed interface Answer { }

    record Charged(String chargeId) implements Answer { }

    record Declined(String reason) implements Answer { }

    /**
     * @param key the same key always means the same charge, however often it is sent
     * @throws RuntimeException when there is no clear answer; the charge may have happened
     */
    Answer charge(String key, String payer, long amount);
}
