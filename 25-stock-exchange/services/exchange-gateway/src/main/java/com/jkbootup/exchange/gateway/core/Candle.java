package com.jkbootup.exchange.gateway.core;

import java.util.ArrayList;
import java.util.List;

/** Open, high, low, close and volume of one span of time. Combining is associative, so minutes make hours and batches make minutes, in any grouping. */
public record Candle(long startSecond, int open, int high, int low, int close, long volume, int trades) {

    public static Candle of(long second, int spanSeconds, int price, int quantity) {
        return new Candle(Math.floorDiv(second, (long) spanSeconds) * spanSeconds, price, price, price, price, quantity, 1);
    }

    /** This one, followed by a later one. */
    public Candle then(Candle later) {
        return new Candle(startSecond, open, Math.max(high, later.high), Math.min(low, later.low), later.close, volume + later.volume, trades + later.trades);
    }

    /** From candles in order of time to longer ones. Spans without a trade are left out, not invented. */
    public static List<Candle> widen(List<Candle> candles, int spanSeconds) {
        List<Candle> out = new ArrayList<>();
        for (Candle c : candles) {
            long start = Math.floorDiv(c.startSecond, (long) spanSeconds) * spanSeconds;
            if (!out.isEmpty() && out.getLast().startSecond == start) out.set(out.size() - 1, out.getLast().then(c));
            else out.add(new Candle(start, c.open, c.high, c.low, c.close, c.volume, c.trades));
        }
        return out;
    }
}
