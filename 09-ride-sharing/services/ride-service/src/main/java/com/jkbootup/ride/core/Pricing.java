package com.jkbootup.ride.core;

/** Fare and surge. Pure functions so they can be tested exhaustively. */
public final class Pricing {
    public static final double BASE_CENTS = 250, PER_KM_CENTS = 120, PER_MIN_CENTS = 30, MIN_FARE_CENTS = 500, MAX_SURGE = 3.0;
    /** Road distance is longer than the straight line; 1.3 is a common urban factor. */
    public static final double DETOUR = 1.3;
    public static final double AVERAGE_SPEED_KMH = 30;

    private Pricing() {}

    /**
     * Surge multiplier from the local demand/supply ratio: 1.0 while supply covers demand, rising smoothly as open requests outnumber
     * available drivers, capped at {@code MAX_SURGE}. Rounded to 0.1 so riders see a stable number. With no drivers at all it is the cap.
     */
    public static double surge(int openRequests, int availableDrivers) {
        if (openRequests <= 0) return 1.0;
        if (availableDrivers <= 0) return MAX_SURGE;
        double ratio = (double) openRequests / availableDrivers;
        if (ratio <= 1.0) return 1.0;
        double m = 1.0 + 0.5 * (ratio - 1.0);               // each extra request per driver adds 0.5x
        return Math.round(Math.min(MAX_SURGE, m) * 10) / 10.0;
    }

    public static long estimateCents(double straightLineM, double surge) {
        double roadKm = straightLineM * DETOUR / 1000.0;
        double minutes = roadKm / AVERAGE_SPEED_KMH * 60.0;
        double fare = (BASE_CENTS + PER_KM_CENTS * roadKm + PER_MIN_CENTS * minutes) * surge;
        return Math.round(Math.max(MIN_FARE_CENTS, fare));
    }

    public static int etaSeconds(double straightLineM) {
        return (int) Math.ceil(straightLineM * DETOUR / 1000.0 / AVERAGE_SPEED_KMH * 3600.0);
    }
}
