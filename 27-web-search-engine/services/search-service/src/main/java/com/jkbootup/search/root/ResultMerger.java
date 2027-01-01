package com.jkbootup.search.root;

import com.jkbootup.search.core.query.Hit;
import com.jkbootup.search.core.text.SimHash;
import java.util.ArrayList;
import java.util.List;

/** Joins the best pages of all shards into one list and keeps only the best of several near-identical pages. */
final class ResultMerger {
    record Found(int shard, Hit hit) { }
    record Merged(List<Found> page, int duplicates) { }

    private ResultMerger() { }

    /**
     * Each shard sent its own best {@code (from + size) · 2}. The true best {@code from + size} are among them, because a page that is not among the best of
     * its own shard cannot be among the best overall. The factor two leaves room for copies that are taken out here.
     */
    static Merged merge(List<Found> all, int from, int size) {
        List<Found> sorted = new ArrayList<>(all);
        sorted.sort((a, b) -> Hit.BEST_FIRST.compare(a.hit(), b.hit()));
        List<Found> kept = new ArrayList<>();
        int duplicates = 0;
        for (Found f : sorted) {
            if (kept.size() == from + size) break;
            long print = f.hit().fingerprint();
            if (print != 0 && kept.stream().anyMatch(k -> SimHash.near(k.hit().fingerprint(), print))) { duplicates++; continue; }
            kept.add(f);
        }
        return new Merged(List.copyOf(kept.subList(Math.min(from, kept.size()), kept.size())), duplicates);
    }
}
