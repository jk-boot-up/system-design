package com.jkbootup.auction.service;

/** Hands an order to the settlement service. Returning normally means that the other side has saved it. */
public interface HandoverClient {
    void deliver(String orderJson) throws Exception;
}
