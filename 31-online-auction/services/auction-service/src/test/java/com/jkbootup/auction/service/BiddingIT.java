package com.jkbootup.auction.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.auction.core.Auction;
import com.jkbootup.auction.core.BidResult;
import com.jkbootup.auction.core.BidResult.Outcome;
import com.jkbootup.auction.store.AuctionStore.StoredBid;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Bids on a real PostgreSQL. Run with: ./gradlew test -PwithContainers */
class BiddingIT extends Stack {
    @Test void twoNodesAndManyBiddersMakeOneOrderThatCanBeReplayed() throws Exception {
        Auction a = camera(Duration.ofMinutes(10));
        BiddingService other = anotherNode();
        var random = new Random(31);
        List<Callable<BidResult>> bids = new ArrayList<>();
        for (int i = 0; i < 1200; i++) {
            var node = i % 2 == 0 ? bidding : other;
            String who = "bidder-" + random.nextInt(25);
            long max = 50_00 + random.nextInt(2_000_00);
            bids.add(() -> node.place(a.id(), who, max, key()));
        }
        int accepted = 0;
        try (var pool = Executors.newFixedThreadPool(64)) {
            for (Future<BidResult> f : pool.invokeAll(bids)) if (f.get().outcome().accepted()) accepted++;
        }

        List<StoredBid> log = store.history(a.id(), Long.MAX_VALUE, 5000);
        log.sort(Comparator.comparingLong(b -> b.result().seq()));
        assertThat(log).hasSize(accepted);
        Auction replayed = a;
        for (int i = 0; i < log.size(); i++) {
            StoredBid b = log.get(i);
            assertThat(b.result().seq()).as("no gap and no number twice").isEqualTo(i + 1);
            var d = rules.place(replayed, b.bidder(), b.max(), b.placedAt());
            assertThat(d.result().outcome()).isEqualTo(b.result().outcome());
            assertThat(d.result().price()).isEqualTo(b.result().price());
            replayed = d.after();
        }
        assertThat(store.find(a.id()).orElseThrow()).as("the row is what the history says").isEqualTo(replayed);
    }

    @Test void theSameBidSentManyTimesAtOnceCountsOnce() throws Exception {
        Auction a = camera(Duration.ofMinutes(10));
        BiddingService other = anotherNode();
        String key = key();
        List<Callable<BidResult>> same = new ArrayList<>();
        for (int i = 0; i < 40; i++) { var node = i % 2 == 0 ? bidding : other; same.add(() -> node.place(a.id(), "asha", 90_00, key)); }
        try (var pool = Executors.newFixedThreadPool(20)) {
            var answers = new ArrayList<BidResult>();
            for (var f : pool.invokeAll(same)) answers.add(f.get());
            assertThat(answers).extracting(BidResult::seq).containsOnly(1L);
            assertThat(answers).extracting(BidResult::outcome).containsOnly(Outcome.LEADING);
            assertThat(answers).filteredOn(r -> !r.replayed()).hasSize(1);
        }
        assertThat(count("SELECT count(*) FROM bid")).isEqualTo(1);
    }

    @Test void aRetryAfterThePriceMovedOnGetsItsFirstAnswer() {
        Auction a = camera(Duration.ofMinutes(10));
        String key = key();
        bidding.place(a.id(), "asha", 60_00, key);
        bidding.place(a.id(), "ben", 500_00, key());
        bidding.place(a.id(), "chen", 400_00, key());           // the price is far above asha's 60 euros now
        BidResult again = bidding.place(a.id(), "asha", 60_00, key);
        assertThat(again.outcome()).isEqualTo(Outcome.LEADING);
        assertThat(again.seq()).isEqualTo(1);
        assertThat(again.replayed()).isTrue();
    }

    @Test void oneKeyForTwoAmountsIsAnErrorAndTwoPeopleMayUseTheSameKey() {
        Auction a = camera(Duration.ofMinutes(10));
        String key = key();
        bidding.place(a.id(), "asha", 60_00, key);
        assertThatThrownBy(() -> bidding.place(a.id(), "asha", 70_00, key)).isInstanceOfSatisfying(Problems.Problem.class, p -> assertThat(p.code).isEqualTo("KEY_REUSED"));
        assertThat(bidding.place(a.id(), "ben", 90_00, key).outcome()).isEqualTo(Outcome.LEADING);
    }

    @Test void whenTheRowIsStuckTheBidderHearsTheTruthAndTheRetryCountsOnce() throws Exception {
        Auction a = camera(Duration.ofMinutes(10));
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Thread holder = Thread.ofVirtual().start(() -> tx.executeWithoutResult(s -> {
            store.lock(a.id());
            held.countDown();
            try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }));
        held.await();
        String key = key();
        try {
            long began = System.nanoTime();
            assertThatThrownBy(() -> bidding.place(a.id(), "asha", 60_00, key)).isInstanceOfSatisfying(Problems.Problem.class, p -> {
                assertThat(p.code).isEqualTo("OUTCOME_UNKNOWN");
                assertThat(p.retry).isTrue();
            });
            assertThat(Duration.ofNanos(System.nanoTime() - began)).as("lock_timeout ends the wait, not the longer patience of the request")
                .isLessThan(properties.bidTimeout());
        } finally {
            release.countDown();                                 // also after a failure, or the next test finds the table locked
            holder.join();
        }
        assertThat(bidding.place(a.id(), "asha", 60_00, key).seq()).isEqualTo(1);
    }

    @Test void theProcessDiesAfterTheCommitAndTheRetryFindsTheBid() {
        Auction a = camera(Duration.ofMinutes(10));
        String key = key();
        bidding.place(a.id(), "asha", 60_00, key);              // saved, but suppose the answer never reached asha
        BiddingService restarted = anotherNode();               // nothing in memory
        BidResult again = restarted.place(a.id(), "asha", 60_00, key);
        assertThat(again.replayed()).isTrue();
        assertThat(store.find(a.id()).orElseThrow().bidCount()).isEqualTo(1);
    }

    @Test void aLateBidMovesTheEndAndTheJobLeavesTheAuctionAlone() {
        Auction a = camera(Duration.ofMinutes(10));
        time.ahead = Duration.ofMinutes(10).minusSeconds(5);
        BidResult r = bidding.place(a.id(), "asha", 60_00, key());
        assertThat(Duration.between(a.endsAt(), r.endsAt())).isBetween(Duration.ofSeconds(25), Duration.ofSeconds(26));
        time.ahead = Duration.ofMinutes(10).plusSeconds(5);
        assertThat(endings.closeDue(10)).as("the first end has passed, the new one has not").isEmpty();
        time.ahead = Duration.ofMinutes(10).plusSeconds(40);
        assertThat(endings.closeDue(10)).hasSize(1);
    }

    /** Why the clock is a statement of its own: read together with the lock, the time is from before the wait. */
    @Test void aTimeReadInTheLockingStatementIsAsOldAsTheWait() throws Exception {
        Auction a = camera(Duration.ofMinutes(10));
        var held = new CountDownLatch(1);
        Thread holder = Thread.ofVirtual().start(() -> tx.executeWithoutResult(s -> {
            store.lock(a.id());
            held.countDown();
            try { Thread.sleep(600); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }));
        held.await();
        tx.executeWithoutResult(s -> {
            Instant together = jdbc.sql("SELECT clock_timestamp() FROM auction WHERE id = ? FOR UPDATE").param(a.id()).query(OffsetDateTime.class).single().toInstant();
            Instant after = time.now();
            assertThat(Duration.between(together, after)).isGreaterThan(Duration.ofMillis(300));
        });
        holder.join();
    }

    @Test void beingOutbidManyTimesIsOneNoticeWithTheLatestPrice() {
        Auction a = camera(Duration.ofMinutes(10));
        long max = 60_00;
        for (int i = 0; i < 5; i++) {
            bidding.place(a.id(), "asha", max += 20_00, key());
            bidding.place(a.id(), "ben", max += 20_00, key());
        }
        while (relay.relayNotices(100) > 0) { }
        var lines = notices.of("asha", 10);
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst().price()).isEqualTo(store.find(a.id()).orElseThrow().price());
        assertThat(notices.of("ben", 10)).as("ben leads, so there is nothing to tell").isEmpty();
    }

    @Test void anUnknownAuctionIsSaidToBeUnknown() {
        assertThatThrownBy(() -> bidding.place(987654, "asha", 60_00, key())).isInstanceOfSatisfying(Problems.Problem.class, p -> assertThat(p.code).isEqualTo("NO_SUCH_AUCTION"));
    }
}
