package com.jkbootup.auction.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.auction.core.Auction.Status;
import com.jkbootup.auction.core.BidResult.Outcome;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class BidRulesTest {
    static final Instant START = Instant.parse("2026-12-07T10:00:00Z"), END = START.plusSeconds(600);
    final BidRules rules = new BidRules(Duration.ofSeconds(30));

    static Auction camera(Long reserve) { return Auction.open(1, "seller", "Camera", 50_00, reserve, START, END); }

    Auction bid(Auction a, String who, long max, Outcome expected) {
        var d = rules.place(a, who, max, START.plusSeconds(1));
        assertThat(d.result().outcome()).isEqualTo(expected);
        return d.after();
    }

    @Test void theOpeningBidLeadsAtTheStartPriceHoweverHighItsMaximum() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        assertThat(a.price()).isEqualTo(50_00);
        assertThat(a.leader()).isEqualTo("asha");
        assertThat(a.minimumBid()).isEqualTo(51_00);
    }

    @Test void aLowerRivalOnlyRaisesThePriceAndIsOutbidAtOnce() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        a = bid(a, "ben", 80_00, Outcome.OUTBID_AT_ONCE);
        assertThat(a.leader()).isEqualTo("asha");
        assertThat(a.price()).isEqualTo(81_00);
    }

    @Test void aHigherRivalPaysOneStepAboveTheOldMaximum() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        var d = rules.place(a, "chen", 200_00, START.plusSeconds(1));
        assertThat(d.after().leader()).isEqualTo("chen");
        assertThat(d.after().price()).isEqualTo(125_00);
        assertThat(d.outbid()).isEqualTo("asha");
    }

    @Test void aRivalNeverPaysMoreThanTheirOwnMaximum() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        assertThat(bid(a, "chen", 121_00, Outcome.LEADING).price()).isEqualTo(121_00);
    }

    @Test void onATieTheEarlierBidKeepsTheLead() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        a = bid(a, "ben", 120_00, Outcome.OUTBID_AT_ONCE);
        assertThat(a.leader()).isEqualTo("asha");
        assertThat(a.price()).isEqualTo(120_00);
    }

    @Test void theLeaderCanRaiseTheirMaximumWithoutPayingMoreAndWithoutMoreTime() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        var d = rules.place(a, "asha", 300_00, END.minusSeconds(1));
        assertThat(d.result().outcome()).isEqualTo(Outcome.MAX_RAISED);
        assertThat(d.after().price()).isEqualTo(50_00);
        assertThat(d.after().endsAt()).isEqualTo(END);
        assertThat(d.after().leaderMax()).isEqualTo(300_00);
    }

    @Test void theLeaderCannotLowerTheirMaximum() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        assertThat(bid(a, "asha", 100_00, Outcome.MAX_NOT_RAISED)).isEqualTo(a);
    }

    @Test void aBidBelowTheMinimumChangesNothing() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        assertThat(bid(a, "ben", 50_99, Outcome.TOO_LOW)).isEqualTo(a);
    }

    @Test void sellersCannotBidOnTheirOwnItem() { bid(camera(null), "seller", 90_00, Outcome.OWN_AUCTION); }

    @Test void aBidBeforeTheStartIsRefused() {
        assertThat(rules.place(camera(null), "asha", 90_00, START.minusMillis(1)).result().outcome()).isEqualTo(Outcome.NOT_STARTED);
    }

    @Test void theLastInstantBeforeTheEndCountsAndTheEndItselfDoesNot() {
        assertThat(rules.place(camera(null), "asha", 90_00, END.minusNanos(1000)).result().outcome()).isEqualTo(Outcome.LEADING);
        assertThat(rules.place(camera(null), "asha", 90_00, END).result().outcome()).isEqualTo(Outcome.ENDED);
    }

    @ParameterizedTest
    @CsvSource({"31, 0", "30, 0", "29, 1", "1, 1"})
    void aLateBidLeavesTheWholeWindowToAnswer(int secondsLeft, int extensions) {
        Instant now = END.minusSeconds(secondsLeft);
        Auction a = rules.place(camera(null), "asha", 90_00, now).after();
        assertThat(a.extensions()).isEqualTo(extensions);
        assertThat(Duration.between(now, a.endsAt())).isGreaterThanOrEqualTo(Duration.ofSeconds(30));
    }

    @Test void aBidThatIsOutbidAtOnceStillExtendsBecauseThePriceMoved() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        assertThat(rules.place(a, "ben", 80_00, END.minusSeconds(2)).after().endsAt()).isEqualTo(END.plusSeconds(28));
    }

    @Test void thePriceJumpsToTheReserveOnceAMaximumReachesIt() {
        Auction a = bid(camera(100_00L), "asha", 80_00, Outcome.LEADING);
        assertThat(a.reserveMet()).isFalse();
        a = bid(a, "ben", 150_00, Outcome.LEADING);
        assertThat(a.price()).isEqualTo(100_00);
        assertThat(a.reserveMet()).isTrue();
    }

    @Test void raisingTheOwnMaximumOverTheReserveMovesThePriceToTheReserve() {
        Auction a = bid(camera(100_00L), "asha", 80_00, Outcome.LEADING);
        assertThat(bid(a, "asha", 110_00, Outcome.MAX_RAISED).price()).isEqualTo(100_00);
    }

    @Test void closingSellsToTheLeaderOnce() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        assertThat(rules.close(a, END.minusNanos(1000))).isEmpty();
        Auction sold = rules.close(a, END).orElseThrow();
        assertThat(sold.status()).isEqualTo(Status.SOLD);
        assertThat(rules.close(sold, END.plusSeconds(5))).isEmpty();
    }

    @Test void withoutBidsOrBelowTheReserveNothingIsSold() {
        assertThat(rules.close(camera(null), END).orElseThrow().status()).isEqualTo(Status.UNSOLD);
        Auction low = bid(camera(100_00L), "asha", 80_00, Outcome.LEADING);
        assertThat(rules.close(low, END).orElseThrow().status()).isEqualTo(Status.UNSOLD);
    }

    @Test void cancellingIsPossibleOnlyBeforeTheFirstBid() {
        assertThat(rules.cancel(camera(null), START).orElseThrow().status()).isEqualTo(Status.CANCELLED);
        assertThat(rules.cancel(bid(camera(null), "asha", 90_00, Outcome.LEADING), START.plusSeconds(2))).isEmpty();
    }

    @Test void stepsNeverShrinkWhenThePriceRises() {
        long last = 0;
        for (long price = 1; price < 12_000_00; price += 7) {
            assertThat(Increments.at(price)).isGreaterThanOrEqualTo(last);
            last = Increments.at(price);
        }
    }

    @Test void theExampleOfTheSpecification() {
        Auction a = bid(camera(null), "asha", 120_00, Outcome.LEADING);
        a = bid(a, "ben", 80_00, Outcome.OUTBID_AT_ONCE);
        a = bid(a, "chen", 200_00, Outcome.LEADING);
        assertThat(a.price()).isEqualTo(125_00);
        assertThat(a.minimumBid()).isEqualTo(130_00);
        assertThat(bid(a, "ben", 90_00, Outcome.TOO_LOW)).isEqualTo(a);
    }

    /** Random auctions compared with a second, simple way to know the answer: sort the maximums. */
    @ParameterizedTest
    @ValueSource(longs = {1, 7, 42, 2026, 31})
    void theHighestAndEarliestMaximumWinsAndPaysAtMostOneStepOverTheSecond(long seed) {
        var random = new Random(seed);
        for (int round = 0; round < 400; round++) {
            Long reserve = random.nextBoolean() ? null : 50_00L + random.nextInt(300_00);
            Auction a = camera(reserve);
            Map<String, Long> best = new HashMap<>();
            String expectedLeader = null;
            long expectedMax = 0;
            for (int i = 0; i < 40; i++) {
                String who = "bidder-" + random.nextInt(6);
                long max = 40_00 + random.nextInt(400_00);
                Auction before = a;
                var d = rules.place(a, who, max, START.plusSeconds(i));
                a = d.after();
                if (!d.result().outcome().accepted()) { assertThat(a).isEqualTo(before); continue; }
                assertThat(a.price()).isBetween(before.price(), a.leaderMax());
                assertThat(a.seq()).isEqualTo(before.seq() + 1);
                best.merge(who, max, Math::max);
                if (max > expectedMax) { expectedMax = max; expectedLeader = who; }
            }
            assertThat(a.leader()).isEqualTo(expectedLeader);
            assertThat(a.leaderMax()).isEqualTo(expectedMax);
            final String winner = expectedLeader;
            long second = best.entrySet().stream().filter(e -> !e.getKey().equals(winner)).mapToLong(Map.Entry::getValue).max().orElse(0);
            assertThat(a.price()).isGreaterThanOrEqualTo(Math.min(second, expectedMax));
            long ceiling = Math.max(50_00, second + Increments.at(second));
            if (reserve != null && expectedMax >= reserve) ceiling = Math.max(ceiling, reserve);
            assertThat(a.price()).isLessThanOrEqualTo(ceiling);
        }
    }

    /** The guard may let a hopeless bid pass, but must never refuse a bid that the rules would accept, however old its copy is. */
    @ParameterizedTest
    @ValueSource(longs = {3, 11, 99})
    void anOldCopyNeverRefusesAGoodBid(long seed) {
        var random = new Random(seed);
        int refused = 0;
        for (int round = 0; round < 500; round++) {
            Auction a = camera(random.nextInt(3) == 0 ? 120_00L : null);
            List<AuctionView> past = new ArrayList<>(List.of(AuctionView.of(a)));
            for (int i = 0; i < 40; i++) {
                String who = "bidder-" + random.nextInt(4);
                long max = random.nextInt(3) == 0 ? a.leaderMax() + 1 + random.nextInt(60) : a.price() - 500 + random.nextInt(3000);
                var early = PriceGuard.refuse(past.get(random.nextInt(past.size())), who, max);
                var d = rules.place(a, who, max, START.plusSeconds(i));
                if (early.isPresent()) { refused++; assertThat(d.result().outcome().accepted()).as("%s bids %d on %s", who, max, a).isFalse(); }
                a = d.after();
                past.add(AuctionView.of(a));
            }
        }
        assertThat(refused).isGreaterThan(1000);
    }

    @Test void theGuardRefusesEverythingOnceTheAuctionIsKnownToBeOver() {
        Auction ended = rules.close(camera(null), END).orElseThrow();
        assertThat(PriceGuard.refuse(AuctionView.of(ended), "asha", 900_00).orElseThrow().outcome()).isEqualTo(Outcome.ENDED);
        assertThat(PriceGuard.refuse(null, "asha", 1)).isEmpty();
    }
}
