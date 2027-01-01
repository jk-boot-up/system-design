package com.jkbootup.metrics.storage;

import com.jkbootup.metrics.chunk.XorChunk;
import com.jkbootup.metrics.model.Points;

import java.util.ArrayList;
import java.util.List;

/** A finished chunk in memory. */
public record ChunkData(Agg agg, long minTime, long maxTime, int count, byte[] bytes) {

    static ChunkData of(Agg agg, XorChunk c) {
        return new ChunkData(agg, c.minTime(), c.maxTime(), c.count(), c.toBytes());
    }

    /** Cuts points into chunks of at most {@link XorChunk#MAX_SAMPLES}. */
    static List<ChunkData> encode(Agg agg, Points p) {
        List<ChunkData> out = new ArrayList<>();
        XorChunk c = new XorChunk();
        for (int i = 0; i < p.size(); i++) {
            if (c.count() == XorChunk.MAX_SAMPLES) {
                out.add(of(agg, c));
                c = new XorChunk();
            }
            c.append(p.time(i), p.value(i));
        }
        if (c.count() > 0) out.add(of(agg, c));
        return out;
    }
}
