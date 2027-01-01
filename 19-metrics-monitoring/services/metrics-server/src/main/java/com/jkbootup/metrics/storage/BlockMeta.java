package com.jkbootup.metrics.storage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a block covers: {@code [minTime, maxTime)}, at one resolution (0 for raw samples, else the window in milliseconds).
 * {@code parents} names the blocks it was merged from: after a crash between "merged block written" and "sources deleted", this is
 * how the leftovers are recognised. Kept as plain lines so that {@code cat meta} answers questions at three in the morning.
 */
public record BlockMeta(long minTime, long maxTime, long resolution, int series, int chunks, long samples, List<String> parents) {

    static BlockMeta of(long minTime, long maxTime, long resolution, List<String> parents) {
        return new BlockMeta(minTime, maxTime, resolution, 0, 0, 0, parents);
    }

    BlockMeta withCounts(int series, int chunks, long samples) {
        return new BlockMeta(minTime, maxTime, resolution, series, chunks, samples, parents);
    }

    public String name() {
        return (resolution == 0 ? "raw" : resolution / 1000 + "s") + "-" + minTime + "-" + maxTime;
    }

    long duration() {
        return maxTime - minTime;
    }

    String toText() {
        return "min_time=" + minTime + "\nmax_time=" + maxTime + "\nresolution_ms=" + resolution + "\nseries=" + series + "\nchunks=" + chunks
                + "\nsamples=" + samples + "\nparents=" + String.join(",", parents) + "\n";
    }

    static BlockMeta parse(String text) {
        Map<String, String> m = new HashMap<>();
        text.lines().forEach(l -> m.put(l.substring(0, l.indexOf('=')), l.substring(l.indexOf('=') + 1)));
        List<String> parents = new ArrayList<>(List.of(m.get("parents").split(",")));
        parents.removeIf(String::isEmpty);
        return new BlockMeta(Long.parseLong(m.get("min_time")), Long.parseLong(m.get("max_time")), Long.parseLong(m.get("resolution_ms")),
                Integer.parseInt(m.get("series")), Integer.parseInt(m.get("chunks")), Long.parseLong(m.get("samples")), parents);
    }
}
