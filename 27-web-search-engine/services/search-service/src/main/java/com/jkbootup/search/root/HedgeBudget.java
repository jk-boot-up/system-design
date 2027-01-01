package com.jkbootup.search.root;

/**
 * Limits the extra requests to a share of the normal ones. Without a limit hedging makes an overload worse: when everything is slow, every request is sent
 * twice, and everything gets slower still.
 */
final class HedgeBudget {
    private static final double MOST = 10;                       // saved up for a sudden stall
    private final double share;
    private double tokens = MOST;

    HedgeBudget(double share) { this.share = share; }

    synchronized void earn() { tokens = Math.min(MOST, tokens + share); }

    synchronized boolean spend() {
        if (tokens < 1) return false;
        tokens--;
        return true;
    }
}
