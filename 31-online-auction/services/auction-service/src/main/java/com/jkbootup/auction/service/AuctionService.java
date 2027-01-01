package com.jkbootup.auction.service;

import com.jkbootup.auction.AuctionProperties;
import com.jkbootup.auction.core.Auction;
import com.jkbootup.auction.core.AuctionView;
import com.jkbootup.auction.core.BidRules;
import com.jkbootup.auction.live.LiveHub;
import com.jkbootup.auction.store.AuctionStore;
import com.jkbootup.auction.store.AuctionStore.StoredBid;
import com.jkbootup.auction.store.TimeSource;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Everything about auctions except bids and endings. */
@Service
public class AuctionService {
    private final AuctionStore store;
    private final BidRules rules;
    private final TimeSource time;
    private final TransactionTemplate tx;
    private final LiveHub hub;
    private final AuctionProperties p;

    public AuctionService(AuctionStore store, BidRules rules, TimeSource time, TransactionTemplate tx, LiveHub hub, AuctionProperties p) {
        this.store = store;
        this.rules = rules;
        this.time = time;
        this.tx = tx;
        this.hub = hub;
        this.p = p;
    }

    public Auction create(String seller, String title, long startPrice, Long reserve, Instant startsAt, Duration length, String key) {
        if (reserve != null && reserve < startPrice) throw Problems.invalid("The reserve price must not be below the start price.");
        if (length.compareTo(p.minimumDuration()) < 0 || length.compareTo(p.maximumDuration()) > 0) {
            throw Problems.invalid("An auction lasts between " + p.minimumDuration() + " and " + p.maximumDuration() + ".");
        }
        Instant now = time.now();
        Instant start = startsAt == null || startsAt.isBefore(now) ? now : startsAt;
        Auction a = store.create(seller, title, startPrice, reserve, start, start.plus(length), key);
        if (!a.title().equals(title) || a.startPrice() != startPrice || !Objects.equals(a.reservePrice(), reserve)) throw Problems.keyReused();
        return a;
    }

    public Auction get(long id) { return store.find(id).orElseThrow(() -> Problems.noAuction(id)); }

    public List<Auction> endingSoon(int limit) { return store.open(limit); }

    public List<StoredBid> history(long id, long beforeSeq, int limit) {
        get(id);
        return store.history(id, beforeSeq, limit);
    }

    public Auction cancel(long id, String user) {
        Auction done = tx.execute(status -> {
            Auction a = store.lock(id).orElseThrow(() -> Problems.noAuction(id));
            if (!a.seller().equals(user)) throw Problems.forbidden("Only the seller can cancel an auction.");
            if (a.status() == Auction.Status.CANCELLED) return a;
            Auction cancelled = rules.cancel(a, Endings.notBefore(a.lastEventAt(), time.now()))
                .orElseThrow(() -> Problems.conflict("CANNOT_CANCEL", "An auction with bids, or one that is over, cannot be cancelled."));
            store.save(cancelled);
            return cancelled;
        });
        hub.announce(AuctionView.of(done));
        return done;
    }
}
