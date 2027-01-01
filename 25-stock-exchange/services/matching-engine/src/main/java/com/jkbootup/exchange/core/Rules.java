package com.jkbootup.exchange.core;

import java.util.List;

/**
 * Everything that decides an outcome and is not in the journal. Two nodes with different rules would reach different states from the same journal,
 * so {@link #fingerprint()} is compared before one follows the other.
 *
 * @param bandPercent how far through the last trade price an order may reach
 * @param haltPercent how far the price may move inside one window before trading in the instrument stops
 */
public record Rules(List<Instrument> instruments, int maxAccounts, int maxOpenOrders, int dedupWindow, int maxQuantity, long maxNotional,
                    int bandPercent, int haltPercent, long haltWindowNanos) {

    public static final byte BUY = 1, SELL = 2;
    /** Kinds: rest in the book; rest but never take; take what is there; all or nothing; take at any price inside the band. */
    public static final byte LIMIT = 1, POST_ONLY = 2, IOC = 3, FOK = 4, MARKET = 5;
    /** In a deposit: money instead of shares. */
    public static final int CASH = -1;

    /** @param listingPrice the reference price, in cents, until the first trade */
    public record Instrument(String ticker, String name, int listingPrice) {}

    public Rules {
        instruments = List.copyOf(instruments);
        for (Instrument i : instruments) {
            if (i.listingPrice() < 1 || i.listingPrice() >= PriceBitmap.SIZE) throw new IllegalArgumentException("listing price of " + i.ticker());
        }
    }

    /** Four invented companies. */
    public static final Rules STANDARD = new Rules(List.of(
            new Instrument("QFTHR", "Quillfeather Paper", 10_000),
            new Instrument("MSGTE", "Mossgate Power", 4_250),
            new Instrument("KTHBR", "Kiteharbour Foods", 2_500),
            new Instrument("ZNTHL", "Zanthel Robotics", 31_000)),
            10_000, 1 << 19, 1 << 18, 1_000_000, 10_000_000_000L, 10, 20, 60_000_000_000L);

    public long fingerprint() {
        long h = 17;
        for (Instrument i : instruments) {
            for (int k = 0; k < i.ticker().length(); k++) h = Mix.of(h, i.ticker().charAt(k));
            h = Mix.of(h, i.listingPrice());
        }
        h = Mix.of(h, maxAccounts);
        h = Mix.of(h, maxOpenOrders);
        h = Mix.of(h, dedupWindow);
        h = Mix.of(h, maxQuantity);
        h = Mix.of(h, maxNotional);
        h = Mix.of(h, bandPercent);
        h = Mix.of(h, haltPercent);
        return Mix.of(h, haltWindowNanos);
    }
}
