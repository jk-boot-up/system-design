package com.jkbootup.auction.core;

import com.jkbootup.auction.core.BidResult.Outcome;
import java.util.Optional;

/**
 * Refuses hopeless bids from a copy of the state that may be old, without the lock.
 *
 * <p>Why an old copy is safe: a price only rises and an ended auction stays ended. A bid that is too low for an old price is too
 * low for every later one. The copy can let a hopeless bid through (the lock will refuse it), but can never refuse a good one.
 *
 * <p>The one bidder who may go below "price plus one step" is the leader raising their own maximum. If the copy names someone
 * else, the present leader took over later, with a maximum of at least the copy's minimum; raising it needs more still. So it is
 * enough to let through whoever the copy names as leader.
 */
public final class PriceGuard {
    private PriceGuard() { }

    public static Optional<BidResult> refuse(AuctionView seen, String bidder, long max) {
        if (seen == null) return Optional.empty();
        if (seen.over()) return refusal(Outcome.ENDED, seen);
        if (!bidder.equals(seen.leader()) && max < seen.minimumBid()) return refusal(Outcome.TOO_LOW, seen);
        return Optional.empty();
    }

    private static Optional<BidResult> refusal(Outcome why, AuctionView v) {
        return Optional.of(new BidResult(why, v.seq(), v.price(), v.minimumBid(), v.endsAt(), false));
    }
}
