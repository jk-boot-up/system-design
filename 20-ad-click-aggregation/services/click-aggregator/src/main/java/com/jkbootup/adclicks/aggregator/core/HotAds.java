package com.jkbootup.adclicks.aggregator.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds the ads with the most clicks in each pane of ten seconds, without a counter for every ad: a count-min sketch counts, and a short list
 * of candidates remembers the names (a sketch can say how often a name came, but not which names came).
 */
public final class HotAds {
    public static final long PANE_MS = 10_000;

    public record Load(String adId, double clicksPerSecond) {}

    private final CountMinSketch sketch;
    private final int keep;
    private final Map<String, Integer> candidates = new HashMap<>();
    private int smallest;
    private long pane = Long.MIN_VALUE;
    private List<Load> completed;
    private volatile List<Load> last = List.of();   // also read by the admin page

    public HotAds(CountMinSketch sketch, int keep) {
        this.sketch = sketch;
        this.keep = keep;
    }

    public void add(String adId, long receivedAt) {
        long p = Math.floorDiv(receivedAt, PANE_MS);
        if (p > pane) {
            if (pane != Long.MIN_VALUE) complete();
            pane = p;
        }
        int estimate = sketch.add(Hash64.of(adId));
        if (candidates.size() < keep || estimate > smallest) {
            candidates.put(adId, estimate);
            // Cut back only when the list has doubled: finding the smallest on every click would cost more than the sketch itself.
            if (candidates.size() > keep * 2) cut();
        }
    }

    private void cut() {
        List<Map.Entry<String, Integer>> best = candidates.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(keep).map(e -> Map.entry(e.getKey(), e.getValue())).toList();
        candidates.clear();
        best.forEach(e -> candidates.put(e.getKey(), e.getValue()));
        smallest = best.getLast().getValue();
    }

    private void complete() {
        completed = last = top();
        candidates.clear();
        smallest = 0;
        sketch.clear();
    }

    private List<Load> top() {
        List<Load> loads = new ArrayList<>();
        candidates.forEach((ad, _) -> loads.add(new Load(ad, sketch.estimate(Hash64.of(ad)) * 1000.0 / PANE_MS)));
        loads.sort(Comparator.comparingDouble(Load::clicksPerSecond).reversed().thenComparing(Load::adId));
        return List.copyOf(loads.subList(0, Math.min(keep, loads.size())));
    }

    /** The loads of the last full pane, once; null when no pane was completed since the last call. */
    public List<Load> takeCompleted() {
        List<Load> c = completed;
        completed = null;
        return c;
    }

    public List<Load> lastPane() {
        return last;
    }
}
