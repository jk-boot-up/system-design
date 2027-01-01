package com.jkbootup.auction.core;

import java.time.Instant;

/**
 * Everything the rules need to decide the next bid: one row, no history. The history is written for people and for audits,
 * never read to decide, so the cost of a bid does not grow with the number of bids before it.
 *
 * @param price     what the leader would pay if the auction ended now; public
 * @param leaderMax the highest amount the leader allowed; secret, shown to nobody but the leader
 * @param seq       rises by one with every accepted bid and with the closing; it is the order of the auction
 * @param lastEventAt time of the latest change; time never runs backwards in one auction, even when the database moves to another machine
 */
public record Auction(long id, String seller, String title, long startPrice, Long reservePrice, Instant startsAt, Instant endsAt,
                      Status status, long price, String leader, long leaderMax, int bidCount, long seq, int extensions, Instant lastEventAt) {

    public enum Status { OPEN, SOLD, UNSOLD, CANCELLED }

    public static Auction open(long id, String seller, String title, long startPrice, Long reservePrice, Instant startsAt, Instant endsAt) {
        return new Auction(id, seller, title, startPrice, reservePrice, startsAt, endsAt, Status.OPEN, startPrice, null, 0, 0, 0, 0, startsAt);
    }

    public boolean reserveMet() {
        return reservePrice == null || (leader != null && leaderMax >= reservePrice);
    }

    /** The lowest maximum that a new bidder may enter. */
    public long minimumBid() {
        return leader == null ? startPrice : price + Increments.at(price);
    }

    Auction afterBid(long newPrice, String newLeader, long newMax, Instant newEnd, Instant at) {
        return new Auction(id, seller, title, startPrice, reservePrice, startsAt, newEnd, status, newPrice, newLeader, newMax,
                bidCount + 1, seq + 1, newEnd.equals(endsAt) ? extensions : extensions + 1, at);
    }

    Auction ended(Status result, Instant at) {
        return new Auction(id, seller, title, startPrice, reservePrice, startsAt, endsAt, result, price, leader, leaderMax,
                bidCount, seq + 1, extensions, at);
    }
}
