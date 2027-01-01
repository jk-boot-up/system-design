package com.jkbootup.metrics.storage;

import com.jkbootup.metrics.chunk.XorChunk;
import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Points;
import com.jkbootup.metrics.model.Stale;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a raw block into one with seven numbers per window. This is about speed, not only space: a graph of 90 days at one sample
 * every 15 s must decode 518 400 samples a series to draw 1 000 pixels; at one window an hour it decodes 2 160.
 */
final class Downsampler {
    private Downsampler() {
    }

    static Path downsample(Block raw, long resolution, Path blocks) throws IOException {
        BlockMeta m = raw.meta();
        try (BlockWriter w = new BlockWriter(blocks, BlockMeta.of(m.minTime(), m.maxTime(), resolution, List.of()))) {
            for (int n : raw.all()) {
                Block.Series s = raw.series(n);
                Points p = new Points();
                for (Block.ChunkRef r : s.chunks()) XorChunk.read(raw.chunk(r).bytes(), r.count(), Long.MIN_VALUE, Long.MAX_VALUE, p);
                add(w, s.labels(), windows(p, resolution));
            }
            return w.finish();
        }
    }

    private static void add(BlockWriter w, Labels labels, Map<Agg, Points> windows) throws IOException {
        List<ChunkData> chunks = new ArrayList<>();
        for (var e : windows.entrySet()) chunks.addAll(ChunkData.encode(e.getKey(), e.getValue()));
        w.add(labels, chunks);
    }

    /** Every aggregate carries the time of the last sample of its window, FIRST the time of the first one. */
    static Map<Agg, Points> windows(Points p, long resolution) {
        Map<Agg, Points> out = new EnumMap<>(Agg.class);
        for (Agg a : Agg.ALL) if (a != Agg.RAW) out.put(a, new Points());
        int i = 0;
        while (i < p.size()) {
            long end = Math.floorDiv(p.time(i), resolution) * resolution + resolution;
            long t0 = 0, t1 = 0;
            double sum = 0, min = Double.NaN, max = Double.NaN, first = 0, last = 0, grown = 0;
            int count = 0;
            for (; i < p.size() && p.time(i) < end; i++) {
                double v = p.value(i);
                if (Stale.is(v)) continue;
                if (count == 0) {
                    first = v;
                    t0 = p.time(i);
                } else grown += v >= last ? v - last : v;            // a smaller value means the process restarted and counted from zero
                sum += v;
                min = min <= v || v != v ? min : v;                    // v != v: a NaN is counted but is no minimum
                max = max >= v || v != v ? max : v;
                last = v;
                t1 = p.time(i);
                count++;
            }
            if (count == 0) continue;
            out.get(Agg.COUNT).add(t1, count);
            out.get(Agg.SUM).add(t1, sum);
            out.get(Agg.MIN).add(t1, min);
            out.get(Agg.MAX).add(t1, max);
            out.get(Agg.FIRST).add(t0, first);
            out.get(Agg.LAST).add(t1, last);
            out.get(Agg.INCREASE).add(t1, grown);
        }
        return out;
    }
}
