package com.jkbootup.metrics.storage;

import com.jkbootup.metrics.chunk.XorChunk;
import com.jkbootup.metrics.model.Points;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Merges neighbouring blocks. Each block repeats the labels and posting lists of its series and has to be opened by every query
 * that touches its time; nine two-hour blocks merged into one of 18 hours store them once.
 */
final class Compactor {
    /** Three blocks become one, and three of those one again: every sample is rewritten at most once per level. */
    static final int FACTOR = 3;

    private Compactor() {
    }

    private static final class Cursor implements Comparable<Cursor> {
        final Block block;
        int next = 0;
        Block.Series series;

        Cursor(Block block) {
            this.block = block;
            advance();
        }

        boolean advance() {
            series = next < block.meta().series() ? block.series(next++) : null;
            return series != null;
        }

        @Override
        public int compareTo(Cursor o) {
            int c = series.labels().compareTo(o.series.labels());
            return c != 0 ? c : Long.compare(block.meta().minTime(), o.block.meta().minTime());
        }
    }

    /** The sources must have the same resolution, be sorted by time and not overlap. */
    static Path merge(List<Block> sources, long minTime, long maxTime, Path blocks) throws IOException {
        List<String> parents = sources.stream().map(b -> b.meta().name()).toList();
        BlockMeta meta = BlockMeta.of(minTime, maxTime, sources.getFirst().meta().resolution(), parents);
        PriorityQueue<Cursor> queue = new PriorityQueue<>();
        for (Block b : sources) {
            Cursor c = new Cursor(b);
            if (c.series != null) queue.add(c);
        }
        try (BlockWriter w = new BlockWriter(blocks, meta)) {
            while (!queue.isEmpty()) {
                Block.Series s = queue.peek().series;
                Map<Agg, List<ChunkData>> byAgg = new EnumMap<>(Agg.class);
                while (!queue.isEmpty() && queue.peek().series.labels().equals(s.labels())) {
                    Cursor c = queue.poll();
                    for (Block.ChunkRef r : c.series.chunks()) byAgg.computeIfAbsent(r.agg(), a -> new ArrayList<>()).add(c.block.chunk(r));
                    if (c.advance()) queue.add(c);
                }
                List<ChunkData> out = new ArrayList<>();
                byAgg.forEach((agg, chunks) -> out.addAll(joinSmall(agg, chunks)));
                w.add(s.labels(), out);
            }
            return w.finish();
        }
    }

    /** Full chunks are copied as they are; runs of small ones, left at the edges of blocks, are packed again. */
    private static List<ChunkData> joinSmall(Agg agg, List<ChunkData> chunks) {
        List<ChunkData> out = new ArrayList<>();
        Points small = new Points();
        for (ChunkData c : chunks) {
            if (c.count() >= XorChunk.MAX_SAMPLES / 2) {
                out.addAll(ChunkData.encode(agg, small));
                small = new Points();
                out.add(c);
            } else XorChunk.read(c.bytes(), c.count(), Long.MIN_VALUE, Long.MAX_VALUE, small);
        }
        out.addAll(ChunkData.encode(agg, small));
        return out;
    }
}
