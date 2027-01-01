package com.jkbootup.exchange.ha;

import java.util.concurrent.atomic.AtomicLongArray;

/** The digest of all events at every 1,024th command, for the last 256 of them. One thread writes, another one reads. */
final class Digests {
    static final int EVERY = 1024;
    private static final int KEEP = 256;
    private final AtomicLongArray seqs = new AtomicLongArray(KEEP), values = new AtomicLongArray(KEEP);

    void at(long seq, long digest) {
        if (seq % EVERY != 0) return;
        int i = (int) (seq / EVERY % KEEP);
        values.set(i, digest);
        seqs.set(i, seq);
    }

    boolean has(long seq) {
        return seqs.get((int) (seq / EVERY % KEEP)) == seq;
    }

    long get(long seq) {
        return values.get((int) (seq / EVERY % KEEP));
    }
}
