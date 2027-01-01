package com.jkbootup.adclicks.collector.core;

/** The record in the raw log. {@code clickedAt} is what the device claims and is not corrected here: the log holds facts, the rules come later. */
public record ClickEvent(String clickId, String adId, String device, String ip, String agent, long issuedAt, long clickedAt, long receivedAt,
                         long priceMicros) {}
