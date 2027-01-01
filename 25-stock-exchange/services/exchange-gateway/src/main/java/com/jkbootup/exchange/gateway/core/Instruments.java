package com.jkbootup.exchange.gateway.core;

import java.util.List;

/** The same list, in the same order, as in the engine: the position is the number on the wire. */
public final class Instruments {
    public record Instrument(int id, String symbol, String name, int listingPrice) {}

    public static final List<Instrument> ALL = List.of(
            new Instrument(0, "QFTHR", "Quillfeather Paper", 10_000),
            new Instrument(1, "MSGTE", "Mossgate Power", 4_250),
            new Instrument(2, "KTHBR", "Kiteharbour Foods", 2_500),
            new Instrument(3, "ZNTHL", "Zanthel Robotics", 31_000));

    private Instruments() {}

    /** @return −1 for an unknown symbol */
    public static int id(String symbol) {
        for (Instrument i : ALL) if (i.symbol().equals(symbol)) return i.id();
        return -1;
    }

    public static String symbol(int id) {
        return id >= 0 && id < ALL.size() ? ALL.get(id).symbol() : "CASH";
    }
}
