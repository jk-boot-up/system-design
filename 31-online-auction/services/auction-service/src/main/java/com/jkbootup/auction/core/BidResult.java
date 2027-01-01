package com.jkbootup.auction.core;

import java.time.Instant;

/** The answer to one bid. For an accepted bid this is exactly what is stored, so that a retry gets the same answer again. */
public record BidResult(Outcome outcome, long seq, long price, long minimumBid, Instant endsAt, boolean replayed) {

    public enum Outcome {
        /** The bidder leads now. */
        LEADING(true),
        /** The bid counted and moved the price, but the leader's maximum is at least as high. */
        OUTBID_AT_ONCE(true),
        /** The leader raised their own maximum; the price did not move because of a rival. */
        MAX_RAISED(true),
        TOO_LOW(false), MAX_NOT_RAISED(false), NOT_STARTED(false), ENDED(false), OWN_AUCTION(false);

        private final boolean accepted;

        Outcome(boolean accepted) { this.accepted = accepted; }

        public boolean accepted() { return accepted; }
    }

    static BidResult refused(Outcome why, Auction a) {
        return new BidResult(why, a.seq(), a.price(), a.minimumBid(), a.endsAt(), false);
    }

    static BidResult counted(Outcome outcome, Auction after) {
        return new BidResult(outcome, after.seq(), after.price(), after.minimumBid(), after.endsAt(), false);
    }
}
