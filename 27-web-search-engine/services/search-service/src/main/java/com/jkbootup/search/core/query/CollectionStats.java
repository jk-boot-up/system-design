package com.jkbootup.search.core.query;

import com.jkbootup.search.core.index.Snapshot;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The counts that BM25 needs: pages, total length, and pages per word. Those of one shard, or the sum over all shards. */
public record CollectionStats(long pages, long totalLength, Map<String, Long> df) {

    public static CollectionStats of(Snapshot s, Collection<String> terms) {
        Map<String, Long> df = new HashMap<>();
        for (String t : terms) df.put(t, s.df(t));
        return new CollectionStats(s.pages(), s.totalLength(), df);
    }

    public static CollectionStats sum(List<CollectionStats> all) {
        long pages = 0, length = 0;
        Map<String, Long> df = new HashMap<>();
        for (CollectionStats s : all) {
            pages += s.pages; length += s.totalLength;
            s.df.forEach((t, n) -> df.merge(t, n, Long::sum));
        }
        return new CollectionStats(pages, length, df);
    }

    public double averageLength() { return pages == 0 ? 1 : (double) totalLength / pages; }
}
