package com.jkbootup.auction.core;

import java.time.Instant;

/**
 * The state that nodes share with each other: complete, not a difference, so that losing one message does no harm. The leader's
 * maximum is deliberately not in it. The leader's name is, because nodes need it; the API replaces it with an alias.
 */
public record AuctionView(long id, long seq, Auction.Status status, long price, long minimumBid, String leader, int bidCount,
                          Instant endsAt, int extensions, boolean reserveMet) {

    public static AuctionView of(Auction a) {
        return new AuctionView(a.id(), a.seq(), a.status(), a.price(), a.minimumBid(), a.leader(), a.bidCount(), a.endsAt(),
                a.extensions(), a.reserveMet());
    }

    public boolean over() { return status != Auction.Status.OPEN; }
}
