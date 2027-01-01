package com.jkbootup.metrics.query;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.scrape.ExpositionParser;
import com.jkbootup.metrics.storage.Head;
import com.jkbootup.metrics.storage.StoreOptions;
import com.jkbootup.metrics.storage.Tsdb;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.stream.Collectors;

/** A store filled with series written as {@code name{labels}} and a list of values, one every ten seconds from time zero. */
public final class TestStore implements AutoCloseable {
    public static final long STEP = 10_000;
    public final Tsdb db;
    final Engine engine;

    public TestStore(Path dir) throws IOException {
        db = new Tsdb(dir, StoreOptions.defaults(), Clock.fixed(Instant.ofEpochSecond(1_000_000), ZoneOffset.UTC));
        engine = new Engine(db, 1_000_000, 10_000);
    }

    /** {@code _} leaves a sample out, {@code stale} ends the series. */
    public TestStore load(String series, String values) throws IOException {
        Labels l = Labels.of(ExpositionParser.labels(series));
        long t = 0;
        for (String v : values.split(" ")) {
            if (!v.equals("_")) db.append(new Head.Batch().add(l, t, v.equals("stale") ? com.jkbootup.metrics.model.Stale.VALUE : Double.parseDouble(v)));
            t += STEP;
        }
        return this;
    }

    /** The answer in one line, series in label order: {@code {a=1} 5, {a=2} 6}. */
    String at(String query, long seconds) {
        Value v = engine.instant(query, seconds * 1000).value();
        if (v instanceof Value.Scalar s) return text(s.values()[0]);
        return ((Value.Vector) v).rows().stream().map(r -> r.labels() + " " + text(r.values()[0])).sorted().collect(Collectors.joining("; "));
    }

    private static String text(double v) {
        String s = String.format(Locale.ROOT, "%.4f", v);
        return s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s;
    }


    @Override
    public void close() throws IOException {
        db.close();
    }
}
