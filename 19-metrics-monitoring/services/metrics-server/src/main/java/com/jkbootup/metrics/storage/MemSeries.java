package com.jkbootup.metrics.storage;

import com.jkbootup.metrics.chunk.XorChunk;
import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Points;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * One series in the head: finished chunks and the one being filled. Its lock is held for one append or for copying chunk
 * references, so a slow query never holds up a scrape.
 */
public final class MemSeries {
    final int id;
    final Labels labels;
    private final long span;
    private final Deque<ChunkData> done = new ArrayDeque<>(4);
    private XorChunk open = new XorChunk();
    private long lastTime = Long.MIN_VALUE;
    /** Removed from the head because it had no samples left. A scraper that still holds it must look the series up again. */
    volatile boolean removed;

    /** @param span the length of a block; a chunk ends where a block will end */
    MemSeries(int id, Labels labels, long span) {
        this.span = span;
        this.id = id;
        this.labels = labels;
    }

    public Labels labels() {
        return labels;
    }

    synchronized long lastTime() {
        return lastTime;
    }

    synchronized long minTime() {
        return done.isEmpty() ? open.minTime() : done.peek().minTime();
    }

    synchronized double lastValue() {
        return open.lastValue();
    }

    synchronized void append(long t, double v) {
        if (open.count() == XorChunk.MAX_SAMPLES || open.count() > 0 && Math.floorDiv(open.minTime(), span) != Math.floorDiv(t, span)) {
            done.add(ChunkData.of(Agg.RAW, open));
            open = new XorChunk();
        }
        open.append(t, v);
        lastTime = t;
    }

    void read(long from, long to, Points into) {
        List<ChunkData> chunks;
        synchronized (this) {
            if (lastTime < from) return;
            chunks = new ArrayList<>(done.size() + 1);
            for (ChunkData c : done) if (c.maxTime() >= from && c.minTime() <= to) chunks.add(c);
            if (open.count() > 0 && open.maxTime() >= from && open.minTime() <= to) chunks.add(ChunkData.of(Agg.RAW, open));
        }
        for (ChunkData c : chunks) XorChunk.read(c.bytes(), c.count(), from, to, into);      // decoding happens outside the lock
    }

    /** The chunks of the block {@code [from, to)}, ready to be written: no chunk crosses the border of a block, so nothing is encoded again. */
    synchronized List<ChunkData> chunks(long from, long to) {
        List<ChunkData> out = new ArrayList<>();
        for (ChunkData c : done) if (c.minTime() >= from && c.maxTime() < to) out.add(c);
        if (open.count() > 0 && open.minTime() >= from && open.maxTime() < to) out.add(ChunkData.of(Agg.RAW, open));
        return out;
    }

    /** Forgets chunks that end before {@code mint}. Returns true when nothing at or after {@code mint} is left. */
    synchronized boolean truncate(long mint) {
        while (!done.isEmpty() && done.peek().maxTime() < mint) done.poll();
        return done.isEmpty() && lastTime < mint;
    }

    synchronized int memoryBytes() {
        int sum = open.byteLength();
        for (ChunkData c : done) sum += c.bytes().length;
        return sum;
    }
}
