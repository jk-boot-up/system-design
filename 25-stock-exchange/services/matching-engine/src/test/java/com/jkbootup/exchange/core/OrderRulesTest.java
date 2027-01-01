package com.jkbootup.exchange.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.jkbootup.exchange.core.Rules.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Each rule of the market in the smallest example that shows it. Prices around 10.00, which is 1,000 ticks. */
class OrderRulesTest {
    private static final int ADA = 1, BEN = 2, CLEO = 3;
    private final MatchingEngine m = new MatchingEngine(Flow.SMALL);
    private long seq, ts = 1;
    private int client;

    @BeforeEach
    void fund() {
        for (int a : new int[]{ADA, BEN, CLEO}) {
            run(Command.deposit(a, -1, CASH, 1_000_000));
            run(Command.deposit(a, -2, 0, 500));
        }
    }

    private List<String> run(Command c) {
        List<String> out = new ArrayList<>();
        c.seq = ++seq;
        if (c.ts == 0) c.ts = ++ts;
        m.apply(c, e -> out.add(e.toString()));
        return out;
    }

    private List<String> order(int account, byte side, byte kind, int price, int quantity) {
        return run(Command.order(account, ++client, 0, side, kind, price, quantity));
    }

    private long id() {
        return seq;
    }

    @Test
    void theBetterPriceTradesFirstAndThenTheOlderOrder() {
        order(ADA, SELL, LIMIT, 1002, 10);
        order(BEN, SELL, LIMIT, 1001, 10); long ben = id();
        order(ADA, SELL, LIMIT, 1001, 10); long ada = id();
        assertThat(order(CLEO, BUY, LIMIT, 1002, 15)).containsExactly("accepted #" + id() + " buy 15@1002",
                "trade 10@1001 #" + id() + " with #" + ben, "trade 5@1001 #" + id() + " with #" + ada, "level sell 1001 = 5 in 1");
    }

    @Test
    void theTradePriceIsThePriceOfTheOrderThatWaitedAndTheRestIsReturned() {
        order(ADA, SELL, LIMIT, 1000, 10);
        order(BEN, BUY, LIMIT, 1050, 10);
        assertThat(m.cash(BEN)).isEqualTo(1_000_000 - 10_000);
        assertThat(m.cashReserved(BEN)).isZero();
        assertThat(m.cash(ADA)).isEqualTo(1_010_000);
        assertThat(m.shares(BEN, 0)).isEqualTo(510);
    }

    @Test
    void whatIsNotTradedRestsAndReservesMoney() {
        order(ADA, SELL, LIMIT, 1000, 4);
        assertThat(order(BEN, BUY, LIMIT, 1000, 10)).last().isEqualTo("level buy 1000 = 6 in 1");
        assertThat(m.cashReserved(BEN)).isEqualTo(6_000);
        assertThat(m.bestBid(0)).isEqualTo(1000);
        assertThat(m.bestAsk(0)).isEqualTo(-1);
    }

    @Test
    void immediateOrCancelNeverRests() {
        order(ADA, SELL, LIMIT, 1000, 4);
        assertThat(order(BEN, BUY, IOC, 1000, 10)).last().isEqualTo("canceled #" + id() + " 6 NOT_FILLED");
        assertThat(m.openOrders()).isZero();
        assertThat(m.cashReserved(BEN)).isZero();
    }

    @Test
    void fillOrKillTradesAllOrNothing() {
        order(ADA, SELL, LIMIT, 1000, 4);
        order(ADA, SELL, LIMIT, 1001, 4);
        assertThat(order(BEN, BUY, FOK, 1001, 9)).containsExactly("rejected CANNOT_FILL");
        assertThat(m.quantityAt(0, SELL, 1000)).isEqualTo(4);
        assertThat(order(BEN, BUY, FOK, 1001, 8)).filteredOn(s -> s.startsWith("trade")).hasSize(2);
    }

    @Test
    void postOnlyRefusesToTake() {
        order(ADA, SELL, LIMIT, 1000, 4);
        assertThat(order(BEN, BUY, POST_ONLY, 1000, 1)).containsExactly("rejected WOULD_CROSS");
        assertThat(order(BEN, BUY, POST_ONLY, 999, 1)).last().isEqualTo("level buy 999 = 1 in 1");
    }

    @Test
    void aMarketOrderStopsAtTheEdgeOfTheBand() {
        order(ADA, SELL, LIMIT, 1099, 5);
        order(ADA, SELL, LIMIT, 1101, 5);           // 10% above 1,000 is 1,100
        assertThat(order(BEN, BUY, MARKET, 0, 10)).filteredOn(s -> s.startsWith("trade")).hasSize(1);
        assertThat(m.quantityAt(0, SELL, 1101)).isEqualTo(5);
    }

    @Test
    void aTypingErrorFarThroughTheMarketIsRefusedButAFarAwayOfferIsNot() {
        assertThat(order(BEN, BUY, LIMIT, 1101, 1)).containsExactly("rejected PRICE_BAND");
        assertThat(order(BEN, SELL, LIMIT, 899, 1)).containsExactly("rejected PRICE_BAND");
        assertThat(order(BEN, BUY, LIMIT, 5, 1)).first().asString().startsWith("accepted");
    }

    @Test
    void nobodyTradesWithThemselves() {
        order(BEN, SELL, LIMIT, 1000, 3);
        order(ADA, SELL, LIMIT, 1000, 5);
        assertThat(order(ADA, BUY, LIMIT, 1000, 10)).contains("trade 3@1000 #" + id() + " with #" + (id() - 2)).last().isEqualTo("canceled #" + id() + " 7 SELF_TRADE");
        assertThat(m.quantityAt(0, SELL, 1000)).isEqualTo(5);
        assertThat(m.cashReserved(ADA)).isZero();
    }

    @Test
    void moneyPromisedToOneOrderCannotBackAnother() {
        assertThat(order(ADA, BUY, LIMIT, 1000, 600)).first().asString().startsWith("accepted");
        assertThat(order(ADA, BUY, LIMIT, 1000, 401)).containsExactly("rejected INSUFFICIENT_FUNDS");
        assertThat(order(ADA, BUY, LIMIT, 1000, 400)).first().asString().startsWith("accepted");
    }

    @Test
    void sharesMustBeOwnedBeforeTheyAreSold() {
        assertThat(order(ADA, SELL, LIMIT, 1000, 501)).containsExactly("rejected INSUFFICIENT_SHARES");
        order(ADA, SELL, LIMIT, 1000, 500);
        assertThat(order(ADA, SELL, LIMIT, 1010, 1)).containsExactly("rejected INSUFFICIENT_SHARES");
    }

    @Test
    void aCancelledOrderGivesItsMoneyBack() {
        order(ADA, BUY, LIMIT, 1000, 10);
        long id = id();
        assertThat(run(Command.cancel(ADA, 0, id))).containsExactly("canceled #" + id + " 10 BY_OWNER", "level buy 1000 = 0 in 0");
        assertThat(m.cashReserved(ADA)).isZero();
        assertThat(run(Command.cancel(ADA, 0, id))).containsExactly("rejected UNKNOWN_ORDER");
    }

    @Test
    void anOrderOfSomebodyElseLooksLikeNoOrder() {
        order(ADA, BUY, LIMIT, 1000, 10);
        assertThat(run(Command.cancel(BEN, 0, id()))).containsExactly("rejected UNKNOWN_ORDER");
        assertThat(m.openOrders()).isEqualTo(1);
    }

    @Test
    void askingForLessKeepsThePlaceInTheQueueAndAskingForMoreLosesIt() {
        order(ADA, SELL, LIMIT, 1000, 10); long ada = id();
        order(BEN, SELL, LIMIT, 1000, 10); long ben = id();
        assertThat(run(Command.replace(ADA, ++client, 0, ada, 1000, 6))).first().isEqualTo("replaced #" + ada + " 6@1000 keeps its place");
        assertThat(order(CLEO, BUY, LIMIT, 1000, 1)).contains("trade 1@1000 #" + id() + " with #" + ada);
        assertThat(run(Command.replace(ADA, ++client, 0, ada, 1000, 8))).first().isEqualTo("replaced #" + ada + " 8@1000");
        assertThat(order(CLEO, BUY, LIMIT, 1000, 1)).contains("trade 1@1000 #" + id() + " with #" + ben);
        assertThat(m.sharesReserved(ADA, 0)).isEqualTo(8);
    }

    @Test
    void aReplaceMayTradeAtOnce() {
        order(ADA, SELL, LIMIT, 1010, 5); long ada = id();
        order(BEN, BUY, LIMIT, 1000, 5); long ben = id();
        assertThat(run(Command.replace(BEN, ++client, 0, ben, 1010, 5))).contains("trade 5@1010 #" + ben + " with #" + ada);
        assertThat(m.openOrders()).isZero();
        assertThat(m.cashReserved(BEN)).isZero();
    }

    @Test
    void aReplaceThatCannotBePaidLeavesTheOldOrderAlone() {
        order(ADA, BUY, LIMIT, 1000, 10); long id = id();
        assertThat(run(Command.replace(ADA, ++client, 0, id, 1000, 1001))).containsExactly("rejected INSUFFICIENT_FUNDS");
        assertThat(m.quantityAt(0, BUY, 1000)).isEqualTo(10);
        assertThat(m.cashReserved(ADA)).isEqualTo(10_000);
    }

    @Test
    void theSameOrderSentTwiceIsOneOrder() {
        run(Command.order(ADA, 77, 0, BUY, LIMIT, 1000, 10));
        long first = id();
        assertThat(run(Command.order(ADA, 77, 0, BUY, LIMIT, 1000, 10))).containsExactly("rejected DUPLICATE (repeated, #" + first + ")");
        assertThat(m.quantityAt(0, BUY, 1000)).isEqualTo(10);
        assertThat(run(Command.order(BEN, 77, 0, BUY, LIMIT, 1000, 10))).first().asString().startsWith("accepted");
    }

    @Test
    void aRefusedOrderSentTwiceGetsTheSameRefusalEvenWhenItWouldFitNow() {
        run(Command.order(ADA, 78, 0, SELL, LIMIT, 1000, 501));
        run(Command.deposit(ADA, -9, 0, 100));
        assertThat(run(Command.order(ADA, 78, 0, SELL, LIMIT, 1000, 501))).containsExactly("rejected INSUFFICIENT_SHARES (repeated, #0)");
    }

    @Test
    void aFastFallStopsTradingUntilSomebodyResumesIt() {
        int[] prices = {920, 850, 790};             // each inside the band of the one before; together more than 20% below 1,000
        List<String> last = List.of();
        for (int p : prices) {
            order(ADA, BUY, LIMIT, p, 1);
            last = order(BEN, SELL, IOC, p, 2);
        }
        assertThat(last).contains("halted 0").last().asString().endsWith("VOLATILITY");
        assertThat(order(CLEO, BUY, LIMIT, 790, 1)).containsExactly("rejected HALTED");
        assertThat(run(Command.admin(Command.RESUME, 0))).containsExactly("resumed 0");
        assertThat(order(CLEO, BUY, LIMIT, 790, 1)).first().asString().startsWith("accepted");
    }

    @Test
    void theSameFallOverALongTimeDoesNotStopTrading() {
        for (int p : new int[]{920, 850, 790}) {
            ts += 2_000_000_000L;                   // longer than the window of one second
            order(ADA, BUY, LIMIT, p, 1);
            order(BEN, SELL, IOC, p, 1);
        }
        assertThat(m.halted(0)).isFalse();
        assertThat(m.lastPrice(0)).isEqualTo(790);
    }

    @Test
    void whileHaltedAnOrderCanStillBeCancelled() {
        order(ADA, BUY, LIMIT, 1000, 1);
        long id = id();
        run(Command.admin(Command.HALT, 0));
        assertThat(run(Command.cancel(ADA, 0, id))).first().asString().startsWith("canceled");
    }

    @Test
    void impossibleOrdersAreRefusedAndChangeNothing() {
        long before = m.cashReserved(ADA);
        assertThat(order(ADA, BUY, LIMIT, 0, 1)).containsExactly("rejected BAD_REQUEST");
        assertThat(order(ADA, BUY, LIMIT, 1000, 0)).containsExactly("rejected BAD_REQUEST");
        assertThat(order(ADA, (byte) 9, LIMIT, 1000, 1)).containsExactly("rejected BAD_REQUEST");
        assertThat(order(ADA, BUY, LIMIT, 1000, 10_001)).containsExactly("rejected TOO_LARGE");
        assertThat(run(Command.order(ADA, ++client, 9, BUY, LIMIT, 1000, 1))).containsExactly("rejected UNKNOWN_SYMBOL");
        assertThat(run(Command.order(0, ++client, 0, BUY, LIMIT, 1000, 1))).containsExactly("rejected BAD_REQUEST");
        assertThat(m.cashReserved(ADA)).isEqualTo(before);
    }

    @Test
    void aGapInTheSequenceIsAnErrorAndNotAGuess() {
        Command c = Command.cancel(ADA, 0, 1);
        c.seq = seq + 2;
        assertThatThrownBy(() -> m.apply(c, e -> {})).isInstanceOf(IllegalStateException.class);
    }
}
