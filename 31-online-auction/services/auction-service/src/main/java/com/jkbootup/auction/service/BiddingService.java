package com.jkbootup.auction.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.jkbootup.auction.AuctionProperties;
import com.jkbootup.auction.core.Auction;
import com.jkbootup.auction.core.AuctionView;
import com.jkbootup.auction.core.BidResult;
import com.jkbootup.auction.core.BidRules;
import com.jkbootup.auction.core.Mailboxes;
import com.jkbootup.auction.core.PriceGuard;
import com.jkbootup.auction.live.LiveHub;
import com.jkbootup.auction.store.AuctionStore;
import com.jkbootup.auction.store.AuctionStore.StoredBid;
import com.jkbootup.auction.store.TimeSource;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Takes bids. The row lock in the database puts them in order, whichever node they came to; the mailbox only makes sure that this
 * node asks for the lock once for many bids. If the mailbox had a fault, bids would be slower, not wrong.
 */
@Service
public class BiddingService {
    private static final Logger log = LoggerFactory.getLogger(BiddingService.class);

    private record Command(String bidder, long max, String key) { }

    /** @param after null when the batch changed nothing that others need to hear about */
    private record Batch(List<Object> replies, Auction after, boolean changed) { }

    private final AuctionStore store;
    private final Endings endings;
    private final BidRules rules;
    private final TimeSource time;
    private final TransactionTemplate tx;
    private final LiveHub hub;
    private final MeterRegistry metrics;
    private final Mailboxes<Long, Command, Object> mailboxes;
    private final java.time.Duration timeout;
    private final DistributionSummary batchSize;
    /** The latest state this node knows, possibly old. {@link PriceGuard} explains why old is good enough. */
    private final Cache<Long, AuctionView> seen = Caffeine.newBuilder().maximumSize(50_000).build();

    public BiddingService(AuctionStore store, Endings endings, BidRules rules, TimeSource time, TransactionTemplate tx, LiveHub hub,
                          MeterRegistry metrics, AuctionProperties p) {
        this.store = store;
        this.endings = endings;
        this.rules = rules;
        this.time = time;
        this.tx = tx;
        this.hub = hub;
        this.metrics = metrics;
        this.timeout = p.bidTimeout();
        this.mailboxes = new Mailboxes<>(Executors.newVirtualThreadPerTaskExecutor(), p.maxBatch(), p.mailboxCapacity(), this::handle);
        this.batchSize = DistributionSummary.builder("auction.bid.batch.size").publishPercentiles(0.5, 0.99).register(metrics);
        Gauge.builder("auction.bid.waiting", mailboxes, Mailboxes::waiting).register(metrics);
    }

    /**
     * @param key chosen by the client, the same for every retry of the same bid
     * @throws Problems.Problem when the auction does not exist, the key was used for another amount, or the node cannot answer now
     */
    public BidResult place(long auctionId, String bidder, long max, String key) {
        Timer.Sample sample = Timer.start(metrics);
        String outcome = "ERROR";
        try {
            BidResult result = placeInOrder(auctionId, bidder, max, key);
            outcome = result.replayed() ? "REPLAYED" : result.outcome().name();
            return result;
        } finally {
            sample.stop(Timer.builder("auction.bid.time").tag("outcome", outcome).register(metrics));
        }
    }

    private BidResult placeInOrder(long auctionId, String bidder, long max, String key) {
        AuctionView known = seen.getIfPresent(auctionId);
        var hopeless = PriceGuard.refuse(known, bidder, max);
        if (hopeless.isPresent()) {
            // It may be the retry of a bid that was accepted when the price was lower. Then the first answer stands. An original that is
            // still on its way cannot be missed here: it would be decided on a state at least as new as "known", and be refused as well.
            for (StoredBid b : store.bidsByKey(auctionId, List.of(key))) if (b.bidder().equals(bidder)) return replay(b, max);
            metrics.counter("auction.bid.refused.early").increment();
            return hopeless.get();
        }
        try {
            Object reply = mailboxes.submit(auctionId, new Command(bidder, max, key)).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (reply instanceof Problems.Problem p) throw p.copy();
            return (BidResult) reply;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Mailboxes.FullException) throw Problems.busy("Too many bids are waiting for this auction. Nothing was recorded.");
            log.warn("batch for auction {} failed: {}", auctionId, e.getCause().toString());
            throw Problems.unknownOutcome();
        } catch (TimeoutException e) {
            throw Problems.unknownOutcome();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw Problems.unknownOutcome();
        }
    }

    /** Decides one batch in one transaction and tells the world after the commit, never before. */
    private List<Object> handle(long auctionId, List<Command> commands) {
        batchSize.record(commands.size());
        long[] clock = {System.nanoTime()};
        Batch batch = tx.execute(status -> decide(auctionId, commands, clock));
        phase("commit", clock);
        if (batch.after() != null) {
            AuctionView view = AuctionView.of(batch.after());
            remember(view);
            if (batch.changed()) hub.announce(view);
        }
        return batch.replies();
    }

    /** Where the time of a batch goes: waiting for the row (with the connection), reading and deciding, writing, committing. */
    private void phase(String name, long[] clock) {
        long now = System.nanoTime();
        metrics.timer("auction.bid.batch.time", "phase", name).record(now - clock[0], TimeUnit.NANOSECONDS);
        clock[0] = now;
    }

    private Batch decide(long auctionId, List<Command> commands, long[] clock) {
        Auction before = store.lock(auctionId).orElse(null);
        phase("lock", clock);
        if (before == null) return new Batch(commands.stream().<Object>map(c -> Problems.noAuction(auctionId)).toList(), null, false);
        Instant now = Endings.notBefore(before.lastEventAt(), time.now());

        // Whoever holds the lock and sees that the time is over ends the auction. Without this, a flood of late bids could keep the row
        // locked and make the closing job, which skips locked rows, wait.
        var ended = endings.endIfDue(before, now);
        Auction state = ended.orElse(before);

        Map<String, StoredBid> known = new HashMap<>();
        for (StoredBid b : store.bidsByKey(auctionId, commands.stream().map(Command::key).toList())) known.put(b.bidder() + '\n' + b.key(), b);

        List<Object> replies = new ArrayList<>(commands.size());
        List<StoredBid> accepted = new ArrayList<>();
        var outbid = new LinkedHashSet<String>();
        for (Command c : commands) {
            StoredBid earlier = known.get(c.bidder() + '\n' + c.key());
            if (earlier != null) {
                replies.add(earlier.max() == c.max() ? replay(earlier, c.max()) : Problems.keyReused());
                continue;
            }
            BidRules.Decision d = rules.place(state, c.bidder(), c.max(), now);
            replies.add(d.result());
            if (!d.result().outcome().accepted()) continue;
            state = d.after();
            var bid = new StoredBid(auctionId, c.bidder(), c.max(), c.key(), d.result(), now);
            accepted.add(bid);
            known.put(c.bidder() + '\n' + c.key(), bid);             // the same bid twice in one batch
            if (d.outbid() != null) outbid.add(d.outbid());
        }
        phase("decide", clock);
        if (!accepted.isEmpty()) {
            store.insertBids(accepted);
            store.save(state);
            outbid.remove(state.leader());                           // lost the lead and won it back within this batch: no news
            endings.tellOutbid(state, outbid);
        }
        phase("write", clock);
        return new Batch(replies, state, ended.isPresent() || !accepted.isEmpty());
    }

    private static BidResult replay(StoredBid b, long max) {
        if (b.max() != max) throw Problems.keyReused();
        BidResult r = b.result();
        return new BidResult(r.outcome(), r.seq(), r.price(), r.minimumBid(), r.endsAt(), true);
    }

    /** Keeps the newest state; batches of this node finish in order, but news from other nodes may arrive late. */
    void remember(AuctionView view) {
        seen.asMap().merge(view.id(), view, (old, fresh) -> fresh.seq() > old.seq() ? fresh : old);
    }
}
