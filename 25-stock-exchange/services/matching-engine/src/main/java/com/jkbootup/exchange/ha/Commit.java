package com.jkbootup.exchange.ha;

import com.jkbootup.exchange.ring.Cursor;

/**
 * Up to which command the outside world may know the outcome. Matching runs ahead of this number; results wait behind it until the command is on this node's
 * disk and, while the standby is in sync, on the standby's disk too.
 */
final class Commit {
    /** Written by the journal thread. */
    final Cursor durable;
    /** Written by the thread that reads the standby's confirmations. */
    final Cursor acked = new Cursor(0);
    /** Turned on before the witness says "in sync" and turned off only after the witness agreed to "solo". */
    volatile boolean standbyRequired;

    Commit(long durableNow, boolean standbyRequired) {
        durable = new Cursor(durableNow);
        this.standbyRequired = standbyRequired;
    }

    long committed() {
        long d = durable.get();
        return standbyRequired ? Math.min(d, acked.get()) : d;
    }
}
