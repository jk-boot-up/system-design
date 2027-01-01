package com.jkbootup.hotel.core;

import java.util.List;

/** Price of a stay in whole cents. Every night is rounded on its own, so the nights on the bill always add up to the total. */
public final class Pricing {
    public static final int LONG_STAY_NIGHTS = 7;
    public static final int LONG_STAY_PCT = 90;

    private Pricing() {}

    public record Quote(long totalCents, long firstNightCents) {}

    /** @param nightlyCents the list price of each night, in date order */
    public static Quote quote(List<Long> nightlyCents, RatePlan plan, int rooms) {
        int stayPct = nightlyCents.size() >= LONG_STAY_NIGHTS ? LONG_STAY_PCT : 100;
        long total = 0, first = 0;
        for (int i = 0; i < nightlyCents.size(); i++) {
            long night = rooms * ((nightlyCents.get(i) * plan.pricePct * stayPct + 5_000) / 10_000);     // half a cent rounds up
            if (i == 0) first = night;
            total += night;
        }
        return new Quote(total, first);
    }
}
