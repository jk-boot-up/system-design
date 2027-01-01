package com.jkbootup.auction.service;

import com.jkbootup.auction.core.Auction;
import com.jkbootup.auction.store.AuctionStore;
import com.jkbootup.auction.store.NoticeStore;
import com.jkbootup.auction.store.NoticeStore.Kind;
import com.jkbootup.auction.store.NoticeStore.Notice;
import com.jkbootup.auction.store.OutboxStore;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Carries saved work to where it is done. Every entry is delivered at least once: a crash after the delivery and before the
 * deletion repeats it. Both receivers are built for that.
 */
@Service
public class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final Duration LEASE = Duration.ofSeconds(30), LONGEST_WAIT = Duration.ofMinutes(5);

    private final OutboxStore outbox;
    private final AuctionStore auctions;
    private final NoticeStore notices;
    private final HandoverClient settlement;
    private final JsonMapper json;
    private final AtomicReference<Double> oldest = new AtomicReference<>(0.0);

    public OutboxRelay(OutboxStore outbox, AuctionStore auctions, NoticeStore notices, HandoverClient settlement, JsonMapper json, MeterRegistry metrics) {
        this.outbox = outbox;
        this.auctions = auctions;
        this.notices = notices;
        this.settlement = settlement;
        this.json = json;
        Gauge.builder("auction.outbox.oldest.age.seconds", oldest, AtomicReference::get).register(metrics);
    }

    /** @return how many orders were delivered */
    public int relaySettlements(int limit) {
        int delivered = 0;
        for (var e : outbox.claim(OutboxStore.SETTLEMENT, limit, LEASE)) {
            try {
                settlement.deliver(e.payload());
                outbox.done(e.id());
                delivered++;
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                return delivered;
            } catch (Exception failed) {
                Duration wait = backoff(e.attempts());
                log.warn("handover {} failed at attempt {}, next in {}: {}", e.payload(), e.attempts(), wait, failed.toString());
                outbox.retryIn(e.id(), wait);                        // never given up: a sold item must be paid for some day
            }
        }
        return delivered;
    }

    public int relayNotices(int limit) {
        var entries = outbox.claim(OutboxStore.NOTICE, limit, LEASE);
        for (var e : entries) {
            Notice n = json.readValue(e.payload(), Notice.class);
            // The bidder may have taken the lead again in the meantime. Old news would only send them to raise their own bid.
            boolean stale = n.kind() == Kind.OUTBID && auctions.find(n.auctionId()).map(Auction::leader).filter(n.user()::equals).isPresent();
            if (!stale) notices.put(n);
            outbox.done(e.id());
        }
        return entries.size();
    }

    public void measure() { oldest.set(outbox.oldestAgeSeconds()); }

    /** 1 s, 2 s, 4 s … up to five minutes. */
    static Duration backoff(int attempts) {
        Duration d = Duration.ofSeconds(1L << Math.min(Math.max(attempts, 1) - 1, 20));
        return d.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : d;
    }
}
