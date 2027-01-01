package com.jkbootup.auction.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.auction.core.Auction;
import com.jkbootup.auction.core.Auction.Status;
import com.jkbootup.auction.core.BidResult;
import com.jkbootup.auction.core.BidResult.Outcome;
import com.jkbootup.auction.store.OutboxStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/** The end of an auction and the way to the payment, on a real PostgreSQL. */
class ClosingIT extends Stack {
    @Test void manyClosersAndLateBiddersEndEachAuctionExactlyOnce() throws Exception {
        List<Auction> all = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            Auction a = camera(Duration.ofMinutes(1));
            bidding.place(a.id(), "asha", 60_00, key());
            all.add(a);
        }
        time.ahead = Duration.ofMinutes(2);
        BiddingService other = anotherNode();
        List<Callable<Integer>> work = new ArrayList<>();
        for (int i = 0; i < 30; i++) work.add(() -> endings.closeDue(5).size());
        for (Auction a : all) work.add(() -> { BidResult r = other.place(a.id(), "ben", 90_00, key()); assertThat(r.outcome()).isEqualTo(Outcome.ENDED); return 0; });
        try (var pool = Executors.newFixedThreadPool(16)) { for (var f : pool.invokeAll(work)) f.get(); }

        assertThat(count("SELECT count(*) FROM auction WHERE status = 'SOLD' AND leader = 'asha' AND seq = 2")).isEqualTo(60);
        assertThat(count("SELECT count(*) FROM outbox WHERE topic = 'settlement'")).isEqualTo(60);
        assertThat(count("SELECT count(*) FROM outbox WHERE topic = 'notice'")).isEqualTo(120);
    }

    @Test void aBatchThatFindsTheTimeOverEndsTheAuctionItself() {
        Auction a = camera(Duration.ofMinutes(1));
        bidding.place(a.id(), "asha", 60_00, key());
        time.ahead = Duration.ofMinutes(2);
        assertThat(bidding.place(a.id(), "ben", 90_00, key()).outcome()).isEqualTo(Outcome.ENDED);
        assertThat(store.find(a.id()).orElseThrow().status()).isEqualTo(Status.SOLD);
        assertThat(endings.closeDue(10)).isEmpty();
    }

    @Test void whenTheEndingCannotBeSavedNothingOfItRemains() {
        Auction a = camera(Duration.ofMinutes(1));
        bidding.place(a.id(), "asha", 60_00, key());
        time.ahead = Duration.ofMinutes(2);
        try {
            tx.executeWithoutResult(s -> {
                endings.endIfDue(store.lock(a.id()).orElseThrow(), time.now());
                throw new IllegalStateException("the process dies before the commit");
            });
        } catch (IllegalStateException expected) { /* that is the scene */ }
        assertThat(store.find(a.id()).orElseThrow().status()).isEqualTo(Status.OPEN);
        assertThat(count("SELECT count(*) FROM outbox WHERE topic = 'settlement'")).isZero();
        assertThat(endings.closeDue(10)).as("the next round ends it").hasSize(1);
    }

    @Test void theHandoverWaitsForASettlementServiceThatIsDown() {
        sold();
        settlement.down = true;
        assertThat(relay.relaySettlements(10)).isZero();
        assertThat(relay.relaySettlements(10)).as("not due again yet").isZero();
        assertThat(count("SELECT count(*) FROM outbox WHERE topic = 'settlement' AND attempts = 1")).isEqualTo(1);
        settlement.down = false;
        jdbc.sql("UPDATE outbox SET next_attempt_at = clock_timestamp()").update();
        assertThat(relay.relaySettlements(10)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM outbox WHERE topic = 'settlement'")).isZero();
    }

    @Test void aLostAnswerMeansTheOrderComesTwiceWithTheSameContent() {
        sold();
        settlement.answerLost = true;
        relay.relaySettlements(10);
        settlement.answerLost = false;
        jdbc.sql("UPDATE outbox SET next_attempt_at = clock_timestamp()").update();
        relay.relaySettlements(10);
        assertThat(settlement.received).hasSize(2);
        assertThat(settlement.received.get(0)).isEqualTo(settlement.received.get(1)).contains("\"buyer\":\"asha\"").contains("\"amount\":5000");
    }

    @Test void aNodeThatDiesDuringADeliveryLeavesTheEntryToAnother() throws Exception {
        sold();
        assertThat(outbox.claim(OutboxStore.SETTLEMENT, 10, Duration.ofMillis(200))).hasSize(1);      // and then nothing more from this node
        assertThat(relay.relaySettlements(10)).isZero();
        Thread.sleep(300);
        assertThat(relay.relaySettlements(10)).isEqualTo(1);
    }

    @Test void aNoticeThatComesTwiceOrLateDoesNotReplaceNewerNews() {
        sold();
        var kind = com.jkbootup.auction.store.NoticeStore.Kind.OUTBID;
        long id = jdbc.sql("SELECT id FROM auction").query(Long.class).single();
        for (long seq : new long[] {7, 9, 8, 9}) notices.put(new com.jkbootup.auction.store.NoticeStore.Notice("ben", id, kind, seq, seq * 100));
        assertThat(notices.of("ben", 10)).singleElement().satisfies(l -> assertThat(l.price()).isEqualTo(900));
    }

    private void sold() {
        Auction a = camera(Duration.ofMinutes(1));
        bidding.place(a.id(), "asha", 60_00, key());
        time.ahead = Duration.ofMinutes(2);
        assertThat(endings.closeDue(10)).hasSize(1);
    }
}
