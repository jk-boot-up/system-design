package com.jkbootup.auction.core;

/**
 * The step between two prices, in cents. It grows with the price, so an auction for a camera does not crawl up in half euros.
 * It must never shrink when the price rises: the early refusal in {@link PriceGuard} depends on that.
 */
public final class Increments {
    private static final long[][] TABLE = {
        {10_00, 50}, {100_00, 1_00}, {500_00, 5_00}, {1_000_00, 10_00}, {5_000_00, 25_00}, {10_000_00, 50_00}
    };
    private static final long TOP = 100_00;

    private Increments() { }

    public static long at(long price) {
        for (long[] row : TABLE) if (price < row[0]) return row[1];
        return TOP;
    }
}
