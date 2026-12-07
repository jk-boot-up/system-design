package com.jkbootup.urlshortener.url.key;

import java.util.function.LongSupplier;

/**
 * Hands out ids from a leased block. The block source is a database sequence that advances by {@code blockSize}
 * per call, so the database is touched once per block, not once per link. A crash loses the rest of a block (gaps only).
 */
public final class BlockAllocator {
    private final LongSupplier blockSource;
    private final long blockSize;
    private long next;
    private long end;

    public BlockAllocator(LongSupplier blockSource, long blockSize) {
        if (blockSize <= 0) throw new IllegalArgumentException("blockSize must be positive");
        this.blockSource = blockSource;
        this.blockSize = blockSize;
    }

    public synchronized long nextId() {
        if (next >= end) {
            next = blockSource.getAsLong();
            end = next + blockSize;
        }
        return next++;
    }
}
