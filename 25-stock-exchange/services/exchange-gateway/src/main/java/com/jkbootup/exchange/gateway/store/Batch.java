package com.jkbootup.exchange.gateway.store;

import com.jkbootup.exchange.gateway.core.Candle;
import com.jkbootup.exchange.gateway.wire.Wire;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Many events folded into few rows before the database sees them: an order that was accepted, half filled and filled in one batch is one INSERT. */
final class Batch {
    static final class OrderChange {
        Wire.Event accepted;
        Integer price;
        /** Absolute, because every event says how much is open afterwards. */
        Integer open;
        int filled;
        long filledValue;
        String status, reason;
        long ts;
    }

    record LevelKey(int symbol, boolean buy, int price) {}
    record BalanceKey(int account, int symbol) {}
    record CandleKey(int symbol, long minute) {}
    record Market(int lastPrice, boolean halted) {}

    final Map<Long, OrderChange> orders = new LinkedHashMap<>();
    final List<Wire.Event> trades = new ArrayList<>();
    final Map<CandleKey, Candle> candles = new HashMap<>();
    final Map<LevelKey, Wire.Event> levels = new HashMap<>();
    final Map<BalanceKey, Long> balances = new HashMap<>();
    final Map<Integer, Integer> lastPrices = new HashMap<>();
    final Map<Integer, Boolean> halts = new HashMap<>();

    void add(Wire.Event e) {
        switch (e.type()) {
            case Wire.ACCEPTED -> {
                OrderChange o = change(e.orderId(), e);
                o.accepted = e;
                o.open = e.quantity();
            }
            case Wire.TRADE -> trade(e);
            case Wire.CANCELED -> {
                OrderChange o = change(e.orderId(), e);
                o.open = 0;
                o.status = "CANCELED";
                o.reason = Wire.reason(e.reason());
            }
            case Wire.REPLACED -> {
                OrderChange o = change(e.orderId(), e);
                o.price = e.price();
                o.open = e.quantity();
            }
            case Wire.LEVEL -> levels.put(new LevelKey(e.symbol(), e.buy(), e.price()), e);
            case Wire.DEPOSITED -> balance(e.account(), e.symbol(), e.otherOrderId());
            case Wire.HALTED -> halts.put(e.symbol(), true);
            case Wire.RESUMED -> halts.put(e.symbol(), false);
            default -> { }                                              // a refused order changed nothing
        }
    }

    private OrderChange change(long id, Wire.Event e) {
        OrderChange o = orders.computeIfAbsent(id, k -> new OrderChange());
        o.ts = e.ts();
        return o;
    }

    private void trade(Wire.Event e) {
        trades.add(e);
        fill(e.orderId(), e, e.remaining());
        fill(e.otherOrderId(), e, e.otherRemaining());
        int buyer = e.buy() ? e.account() : e.otherAccount(), seller = e.buy() ? e.otherAccount() : e.account();
        long money = (long) e.price() * e.quantity();
        balance(buyer, Wire.CASH, -money);
        balance(buyer, e.symbol(), e.quantity());
        balance(seller, Wire.CASH, money);
        balance(seller, e.symbol(), -e.quantity());
        Candle c = Candle.of(e.ts() / 1_000_000_000, 60, e.price(), e.quantity());
        candles.merge(new CandleKey(e.symbol(), c.startSecond()), c, Candle::then);
        lastPrices.put(e.symbol(), e.price());
    }

    private void fill(long id, Wire.Event e, int open) {
        OrderChange o = change(id, e);
        o.open = open;
        o.filled += e.quantity();
        o.filledValue += (long) e.price() * e.quantity();
        if (open == 0) o.status = "FILLED";
    }

    private void balance(int account, int symbol, long delta) {
        balances.merge(new BalanceKey(account, symbol), delta, Long::sum);
    }
}
