package com.jkbootup.auction.service;

import com.jkbootup.auction.core.Auction;
import com.jkbootup.auction.core.Auction.Status;
import com.jkbootup.auction.core.AuctionView;
import com.jkbootup.auction.core.BidRules;
import com.jkbootup.auction.live.LiveHub;
import com.jkbootup.auction.store.AuctionStore;
import com.jkbootup.auction.store.NoticeStore.Kind;
import com.jkbootup.auction.store.NoticeStore.Notice;
import com.jkbootup.auction.store.OutboxStore;
import com.jkbootup.auction.store.TimeSource;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ends auctions. Two callers use {@link #endIfDue}: the closing job on every node, and any batch of bids that finds the time
 * over. Both hold the row lock, and the rules end only an open auction, so the second caller finds nothing to do. The result, the
 * order for the payment and the notices are saved in the same transaction: all of them or none.
 */
@Service
public class Endings {
    /** The order that is handed over to the settlement service. */
    public record SettlementOrder(long auctionId, String buyer, String seller, long amount, String title, Instant soldAt) { }

    private final AuctionStore store;
    private final OutboxStore outbox;
    private final BidRules rules;
    private final TimeSource time;
    private final TransactionTemplate tx;
    private final LiveHub hub;
    private final JsonMapper json;
    private final MeterRegistry metrics;

    public Endings(AuctionStore store, OutboxStore outbox, BidRules rules, TimeSource time, TransactionTemplate tx, LiveHub hub,
                   JsonMapper json, MeterRegistry metrics) {
        this.store = store;
        this.outbox = outbox;
        this.rules = rules;
        this.time = time;
        this.tx = tx;
        this.hub = hub;
        this.json = json;
        this.metrics = metrics;
    }

    /** Must run inside the transaction that holds the lock on the auction. */
    Optional<Auction> endIfDue(Auction locked, Instant now) {
        Optional<Auction> ended = rules.close(locked, now);
        ended.ifPresent(a -> {
            store.save(a);
            if (a.status() == Status.SOLD) {
                outbox.add(OutboxStore.SETTLEMENT, Long.toString(a.id()),
                    json.writeValueAsString(new SettlementOrder(a.id(), a.leader(), a.seller(), a.price(), a.title(), a.lastEventAt())));
                tell(a, a.leader(), Kind.WON);
                tell(a, a.seller(), Kind.ITEM_SOLD);
            } else {
                tell(a, a.seller(), Kind.ITEM_UNSOLD);
            }
            metrics.counter("auction.ended", "result", a.status().name()).increment();
            metrics.timer("auction.close.lag").record(Duration.between(a.endsAt(), now));
        });
        return ended;
    }

    /** One round of the closing job. @return the auctions that this call ended */
    public List<Auction> closeDue(int limit) {
        List<Auction> ended = tx.execute(status -> {
            var done = new ArrayList<Auction>();
            Instant now = time.now();
            for (Auction a : store.lockDue(now, limit)) endIfDue(a, notBefore(a.lastEventAt(), now)).ifPresent(done::add);
            return done;
        });
        ended.forEach(a -> hub.announce(AuctionView.of(a)));
        return ended;
    }

    void tellOutbid(Auction a, Collection<String> users) { users.forEach(u -> tell(a, u, Kind.OUTBID)); }

    private void tell(Auction a, String user, Kind kind) {
        outbox.add(OutboxStore.NOTICE, a.id() + ":" + a.seq() + ":" + kind + ":" + user,
            json.writeValueAsString(new Notice(user, a.id(), kind, a.seq(), a.price())));
    }

    /** After a move to another database machine its clock may be slightly behind. Within one auction time must not go back. */
    static Instant notBefore(Instant last, Instant now) { return now.isBefore(last) ? last : now; }
}
