package com.jkbootup.adclicks.aggregator.core;

/**
 * One click as the collector wrote it to the raw log. The raw log is never changed, so every rule reads these facts and none of them
 * writes back.
 *
 * @param clickId     the id of the impression that was clicked: one impression can be billed once, so it is also the idempotency key
 * @param device      keyed hash of the device id
 * @param ip          keyed hash of the network address
 * @param issuedAt    when the ad was shown (signed by the ad server)
 * @param clickedAt   what the device says; phones have wrong clocks and send later when they were offline
 * @param receivedAt  when a collector got it; also the Kafka record timestamp
 * @param priceMicros the price agreed at the auction, in millionths of a dollar
 */
public record Click(String clickId, String adId, String device, String ip, String agent, long issuedAt, long clickedAt, long receivedAt,
                    long priceMicros) {

    /**
     * Event time. A click cannot happen after it was received, so a clock that runs ahead is cut back. Without this, one phone set to next
     * year would push the watermark to next year and make every other click late.
     */
    public long eventTime() {
        return Math.min(clickedAt, receivedAt);
    }
}
