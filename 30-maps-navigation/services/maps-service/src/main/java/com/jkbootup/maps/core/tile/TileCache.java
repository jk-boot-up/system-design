package com.jkbootup.maps.core.tile;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

/**
 * Keeps finished tiles up to a number of bytes and throws out the one that was not asked for the longest. When many ask for the same missing
 * tile, one builds it and the others wait for that one.
 */
public final class TileCache {
    private final long maxBytes;
    private final Map<Long, CompletableFuture<byte[]>> tiles = new LinkedHashMap<>(256, 0.75f, true);
    private long bytes;
    public final LongAdder hits = new LongAdder(), builds = new LongAdder();

    public TileCache(long maxBytes) { this.maxBytes = maxBytes; }

    public static long key(int z, int x, int y) { return (long) z << 48 | (long) x << 24 | y; }

    public byte[] get(long key, Supplier<byte[]> build) {
        CompletableFuture<byte[]> mine = null, f;
        synchronized (this) {
            f = tiles.get(key);
            if (f == null) tiles.put(key, f = mine = new CompletableFuture<>());
        }
        if (mine == null) { hits.increment(); return f.join(); }
        try {
            builds.increment();
            byte[] b = build.get();
            mine.complete(b);
            synchronized (this) { bytes += b.length; evict(); }
            return b;
        } catch (RuntimeException | Error e) {
            synchronized (this) { tiles.remove(key, mine); }        // the next one may try again
            mine.completeExceptionally(e);
            throw e;
        }
    }

    private void evict() {
        Iterator<CompletableFuture<byte[]>> i = tiles.values().iterator();
        while (bytes > maxBytes && i.hasNext()) {
            CompletableFuture<byte[]> f = i.next();
            if (!f.isDone() || f.isCompletedExceptionally()) continue;
            bytes -= f.join().length;
            i.remove();
        }
    }

    public synchronized long bytes() { return bytes; }
    public synchronized int size() { return tiles.size(); }
}
