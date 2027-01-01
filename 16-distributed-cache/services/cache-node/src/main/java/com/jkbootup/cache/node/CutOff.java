package com.jkbootup.cache.node;

/**
 * Remembers whether this node may have missed deletes. While it was away, others answered for its keys, and when it comes back it must
 * forget what it has. A node that has just joined is silent for a moment too, but it has missed nothing: the entries that it holds were
 * sent to it for the new map, sometimes before it has heard of that map itself, and throwing them away would waste the whole transfer.
 */
final class CutOff {
    private static final long WELL_AFTER = 2000;

    private final long fenceAfter;
    private long memberSince = -1, servingSince = -1;
    private boolean cutOff;

    CutOff(long fenceAfter) {
        this.fenceAfter = fenceAfter;
    }

    /** @param member on the map before the latest step, so that the step in which it joins does not count as an absence */
    void update(long now, boolean member, boolean serving) {
        if (!member) {
            memberSince = servingSince = -1;
            return;
        }
        if (memberSince < 0) memberSince = now;
        if (serving) {
            if (servingSince < 0) servingSince = now;
            if (now - servingSince > WELL_AFTER) cutOff = false;
        } else {
            if (servingSince >= 0 || now - memberSince > fenceAfter) cutOff = true;
            servingSince = -1;
        }
    }

    boolean happened() {
        return cutOff;
    }

    void forgotten() {
        cutOff = false;
    }
}
