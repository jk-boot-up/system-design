package com.jkbootup.proximity.friends.core;

/**
 * Lets a position through only when it is news. Each position that passes is sent to every friend who is online, so one that is stopped here
 * saves its whole fan-out. One gate for each connection; not safe for several threads at once.
 */
public final class UpdateGate {
    private final long minIntervalMillis, heartbeatMillis;
    private final double minMoveMetres;
    private Geo.Spot last;
    private long lastAt;

    public UpdateGate(long minIntervalMillis, double minMoveMetres, long heartbeatMillis) {
        this.minIntervalMillis = minIntervalMillis;
        this.minMoveMetres = minMoveMetres;
        this.heartbeatMillis = heartbeatMillis;
    }

    public boolean pass(Geo.Spot now, long at) {
        if (last != null) {
            if (at - lastAt < minIntervalMillis) return false;
            if (at - lastAt < heartbeatMillis && Geo.distance(last, now) < minMoveMetres) return false;
        }
        last = now;
        lastAt = at;
        return true;
    }

    /** After a failed or refused publication: the next position must pass, whatever it is. */
    public void forget() { last = null; }
}
