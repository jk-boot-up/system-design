package com.jkbootup.metrics.scrape;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Stale;
import com.jkbootup.metrics.storage.Head;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * One place that exposes metrics, and what we remember about it between scrapes. Only the thread of the target uses the cache; the
 * fields for the status page are volatile.
 */
public final class Target {
    private static final class Known {
        final Head.Batch.Entry entry;
        long round;

        Known(Head.Batch.Entry entry) {
            this.entry = entry;
        }
    }

    final TargetGroup group;
    final URI uri;
    final Labels identity;
    private final Map<String, Known> series = new HashMap<>();
    private final Map<String, Head.Batch.Entry> own = new HashMap<>();
    private long round;

    volatile String health = "unknown", error = "";
    volatile long lastScrape, lastDurationMs;
    volatile int lastSamples;

    Target(TargetGroup group, String address) {
        this.group = group;
        String withPath = address.contains("/") ? address : address + "/metrics";
        this.uri = URI.create("http://" + withPath);
        TreeMap<String, String> m = new TreeMap<>(group.labels());
        m.put("job", group.job());
        m.put("instance", withPath.endsWith("/metrics") ? withPath.substring(0, withPath.length() - "/metrics".length()) : withPath);
        this.identity = Labels.of(m);
    }

    /**
     * Turns the text of a scrape into a batch. A series that was there last time and is not now gets a stale marker, so that graphs
     * end where the series ended.
     *
     * @return the number of samples in the text
     */
    int fill(Head.Batch batch, String text, long time) {
        round++;
        List<String> fresh = new ArrayList<>();
        int n;
        try {
            n = parse(batch, text, time, fresh);
        } catch (RuntimeException e) {
            // Nothing of this text will be stored. Its new series must be forgotten again, or the clean-up would create them only to end them.
            fresh.forEach(series::remove);
            throw e;
        }
        for (Iterator<Known> it = series.values().iterator(); it.hasNext(); ) {
            Known k = it.next();
            if (k.round == round) continue;
            batch.add(k.entry, time, Stale.VALUE);
            it.remove();
        }
        return n;
    }

    private int parse(Head.Batch batch, String text, long time, List<String> fresh) {
        return ExpositionParser.parse(text, (key, value, own) -> {
            // Timestamps in the text are ignored: all samples of a scrape were true at the moment of the scrape.
            Known k = series.get(key);
            if (k == null) {
                batch.add(withIdentity(key), time, value);
                series.put(key, k = new Known(batch.last()));
                fresh.add(key);
            } else if (k.round != round) batch.add(k.entry, time, value);
            k.round = round;
            if (group.sampleLimit() > 0 && batch.size() > group.sampleLimit())
                throw new IllegalStateException("more than the limit of " + group.sampleLimit() + " samples");
        });
    }

    /** After a failed scrape we know nothing about any of its series. */
    void markAllStale(Head.Batch batch, long time) {
        for (Known k : series.values()) batch.add(k.entry, time, Stale.VALUE);
        series.clear();
    }

    /** {@code up} and friends: what the scraper says about the target, whether or not the target can speak for itself. */
    void report(Head.Batch batch, String metric, long time, double value) {
        Head.Batch.Entry e = own.get(metric);
        if (e != null) batch.add(e, time, value);
        else {
            batch.add(identity.with(Labels.NAME, metric), time, value);
            own.put(metric, batch.last());
        }
    }

    void markReportsStale(Head.Batch batch, long time) {
        for (Head.Batch.Entry e : own.values()) batch.add(e, time, Stale.VALUE);
    }

    /** Our labels win: a target must not be able to write into the series of another. Its own label is kept as {@code exported_…}. */
    private Labels withIdentity(String key) {
        TreeMap<String, String> m = ExpositionParser.labels(key);
        for (int i = 0; i < identity.size(); i++) {
            String theirs = m.put(identity.name(i), identity.value(i));
            if (theirs != null) m.put("exported_" + identity.name(i), theirs);
        }
        return Labels.of(m);
    }
}
