package com.jkbootup.hotel.core;

/** What the guest buys along with the room: a price and a promise about changing their mind. */
public enum RatePlan {
    /** Full price; free cancellation until check-in time two days before; after that the first night is kept. */
    FLEX(100, 2),
    /** 12 % cheaper; nothing is given back. */
    SAVER(88, null);

    public final int pricePct;
    public final Integer freeCancelDays;

    RatePlan(int pricePct, Integer freeCancelDays) {
        this.pricePct = pricePct;
        this.freeCancelDays = freeCancelDays;
    }

    public long refund(long totalCents, long firstNightCents, boolean inTime) {
        if (freeCancelDays == null) return 0;
        return inTime ? totalCents : totalCents - firstNightCents;
    }
}
