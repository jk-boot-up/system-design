package com.jkbootup.urlshortener.clicks;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Folds a batch of events into per-link, per-day counts, so a batch of 1,000 clicks becomes a handful of upserts. */
final class ClickAggregator {
    record Bucket(String key, LocalDate day) {}

    private ClickAggregator() {}

    static Map<Bucket, Long> aggregate(List<ClickEvent> events) {
        Map<Bucket, Long> counts = new HashMap<>();
        for (ClickEvent e : events) counts.merge(new Bucket(e.key(), e.day()), 1L, Long::sum);
        return counts;
    }
}
