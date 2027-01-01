package com.jkbootup.cache.store;

import java.util.concurrent.atomic.LongAdder;

/** What happened in the store since the start. */
public final class StoreStats {
    public final LongAdder hits = new LongAdder(), misses = new LongAdder(), evictions = new LongAdder(), expirations = new LongAdder(),
            leasesGranted = new LongAdder(), leaseWaits = new LongAdder(), leaseRefusals = new LongAdder(), staleWrites = new LongAdder();
}
