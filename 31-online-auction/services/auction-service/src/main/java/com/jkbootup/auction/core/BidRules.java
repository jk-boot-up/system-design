package com.jkbootup.auction.core;

import com.jkbootup.auction.core.Auction.Status;
import com.jkbootup.auction.core.BidResult.Outcome;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * The rules of an open, rising auction with maximum (proxy) bids. A pure function of the state, the bid and the time: no clock,
 * no store, no lock. Whoever holds the auction's lock calls it, so the same code decides in tests, in production and in a replay.
 */
public final class BidRules {
    private final Duration extensionWindow;

    /** @param extensionWindow a bid that arrives with less time left than this moves the end to "now plus this window" */
    public BidRules(Duration extensionWindow) { this.extensionWindow = extensionWindow; }

    /** @param outbid the bidder who lost the lead through this bid, or null */
    public record Decision(Auction after, BidResult result, String outbid) { }

    public Decision place(Auction a, String bidder, long max, Instant now) {
        if (a.status() != Status.OPEN || !now.isBefore(a.endsAt())) return refuse(Outcome.ENDED, a);
        if (now.isBefore(a.startsAt())) return refuse(Outcome.NOT_STARTED, a);
        if (bidder.equals(a.seller())) return refuse(Outcome.OWN_AUCTION, a);
        if (bidder.equals(a.leader())) return raiseOwnMaximum(a, max, now);
        if (max < a.minimumBid()) return refuse(Outcome.TOO_LOW, a);

        if (a.leader() == null) {
            return lead(a, bidder, max, a.startPrice(), now);
        }
        if (max > a.leaderMax()) {
            // The newcomer pays one step more than the old maximum, but never more than they allowed.
            return lead(a, bidder, max, Math.min(max, a.leaderMax() + Increments.at(a.leaderMax())), now);
        }
        // The leader's maximum answers for them. On a tie the earlier bid keeps the lead, at the full amount.
        long price = Math.min(a.leaderMax(), max + Increments.at(max));
        Auction after = a.afterBid(withReserve(a, price, a.leaderMax()), a.leader(), a.leaderMax(), extended(a, now), now);
        return new Decision(after, BidResult.counted(Outcome.OUTBID_AT_ONCE, after), null);
    }

    /** Ends the auction if its time is over. Empty when it is already ended or not yet due, so calling it twice changes nothing. */
    public Optional<Auction> close(Auction a, Instant now) {
        if (a.status() != Status.OPEN || now.isBefore(a.endsAt())) return Optional.empty();
        boolean sold = a.leader() != null && a.reserveMet();
        return Optional.of(a.ended(sold ? Status.SOLD : Status.UNSOLD, now));
    }

    /** A seller may withdraw an item only while nobody has bid on it. */
    public Optional<Auction> cancel(Auction a, Instant now) {
        if (a.status() != Status.OPEN || a.bidCount() > 0 || !now.isBefore(a.endsAt())) return Optional.empty();
        return Optional.of(a.ended(Status.CANCELLED, now));
    }

    private Decision lead(Auction a, String bidder, long max, long price, Instant now) {
        Auction after = a.afterBid(withReserve(a, price, max), bidder, max, extended(a, now), now);
        return new Decision(after, BidResult.counted(Outcome.LEADING, after), a.leader());
    }

    private Decision raiseOwnMaximum(Auction a, long max, Instant now) {
        if (max <= a.leaderMax()) return refuse(Outcome.MAX_NOT_RAISED, a);
        // No extension: rivals learn nothing they would need time to answer, and a leader must not be able to stretch the auction.
        Auction after = a.afterBid(withReserve(a, a.price(), max), a.leader(), max, a.endsAt(), now);
        return new Decision(after, BidResult.counted(Outcome.MAX_RAISED, after), null);
    }

    /** Once a maximum reaches the hidden reserve, the price goes straight to the reserve: below it the seller would not sell. */
    private static long withReserve(Auction a, long price, long max) {
        return a.reservePrice() != null && max >= a.reservePrice() ? Math.max(price, a.reservePrice()) : price;
    }

    private Instant extended(Auction a, Instant now) {
        Instant earliestEnd = now.plus(extensionWindow);
        return earliestEnd.isAfter(a.endsAt()) ? earliestEnd : a.endsAt();
    }

    private static Decision refuse(Outcome why, Auction a) { return new Decision(a, BidResult.refused(why, a), null); }
}
