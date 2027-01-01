package com.jkbootup.metrics.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import com.jkbootup.metrics.query.Durations;
import com.jkbootup.metrics.rules.AlertRule;
import com.jkbootup.metrics.rules.RuleEngine;
import com.jkbootup.metrics.scrape.TargetGroup;
import com.jkbootup.metrics.storage.StoreOptions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** The configuration file. A mistake stops the start with a sentence that names it: a rule that is silently ignored is an outage later. */
public record Config(StoreOptions store, long syncMs, long ruleIntervalMs, List<TargetGroup> scrape, List<RuleEngine.Recording> recordings,
                     List<AlertRule> alerts, List<String> routers, long resendMs, Map<String, String> externalLabels) {

    public static Config read(Path file, Map<String, String> env) throws IOException {
        return parse(Files.readString(file), env);
    }

    static Config parse(String yaml, Map<String, String> env) throws IOException {
        JsonNode root = new YAMLMapper().readTree(yaml);
        only(root, "the file", Set.of("store", "scrape", "rules", "alerting", "externalLabels"));
        JsonNode s = root.path("store"), a = root.path("alerting"), r = root.path("rules");
        only(s, "store", Set.of("block", "levels", "retention", "retentionBytes", "downsample", "maxSeries", "sync"));
        only(a, "alerting", Set.of("routers", "resend"));
        only(r, "rules", Set.of("interval", "record", "alert"));
        StoreOptions d = StoreOptions.defaults();
        List<StoreOptions.Downsample> coarse = d.downsample();
        if (s.has("downsample")) {
            coarse = new ArrayList<>();
            for (JsonNode n : s.path("downsample")) coarse.add(new StoreOptions.Downsample(duration(n, "resolution", 0), duration(n, "retention", 0)));
        }
        StoreOptions store = new StoreOptions(duration(s, "block", d.block().toMillis()), s.path("levels").asInt(d.levels()),
                duration(s, "retention", d.retention().toMillis()), coarse, s.path("retentionBytes").asLong(0), s.path("maxSeries").asInt(d.maxSeries()),
                d.walSegmentBytes());

        JsonNode scrape = root.path("scrape");
        only(scrape, "scrape", Set.of("interval", "timeout", "sampleLimit", "jobs"));
        List<TargetGroup> groups = new ArrayList<>();
        for (JsonNode g : scrape.path("jobs")) {
            only(g, "a scrape job", Set.of("job", "targets", "labels", "interval", "timeout", "sampleLimit"));
            long interval = duration(g, "interval", duration(scrape, "interval", 15_000).toMillis()).toMillis();
            long timeout = duration(g, "timeout", duration(scrape, "timeout", Math.min(10_000, interval)).toMillis()).toMillis();
            groups.add(new TargetGroup(g.path("job").asText(), texts(g.path("targets")), map(g.path("labels")), interval, timeout,
                    g.path("sampleLimit").asInt(scrape.path("sampleLimit").asInt(10_000))));
        }
        List<RuleEngine.Recording> recordings = new ArrayList<>();
        for (JsonNode n : r.path("record")) {
            only(n, "a recording rule", Set.of("name", "expr"));
            recordings.add(new RuleEngine.Recording(text(n, "name"), text(n, "expr")));
        }
        List<AlertRule> alerts = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (JsonNode n : r.path("alert")) {
            only(n, "an alert rule", Set.of("name", "expr", "for", "keepFiringFor", "labels", "annotations"));
            String name = text(n, "name");
            if (!names.add(name)) throw new IllegalArgumentException("two alert rules are called " + name);
            alerts.add(new AlertRule(name, text(n, "expr"), duration(n, "for", 0).toMillis(), duration(n, "keepFiringFor", 0).toMillis(),
                    map(n.path("labels")), map(n.path("annotations"))));
        }
        Map<String, String> external = map(root.path("externalLabels"));
        if (env.containsKey("REPLICA")) external.put("replica", env.get("REPLICA"));
        return new Config(store, duration(s, "sync", 1000).toMillis(), duration(r, "interval", 15_000).toMillis(), groups, recordings, alerts,
                texts(a.path("routers")), duration(a, "resend", 60_000).toMillis(), external);
    }

    private static void only(JsonNode n, String where, Set<String> known) {
        n.fieldNames().forEachRemaining(f -> {
            if (!known.contains(f)) throw new IllegalArgumentException("unknown setting '" + f + "' in " + where + "; known: " + new java.util.TreeSet<>(known));
        });
    }

    private static String text(JsonNode n, String field) {
        if (!n.hasNonNull(field)) throw new IllegalArgumentException("'" + field + "' is missing in " + n);
        return n.get(field).asText();
    }

    private static Duration duration(JsonNode n, String field, long otherwiseMs) {
        return Duration.ofMillis(n.hasNonNull(field) ? Durations.millis(n.get(field).asText()) : otherwiseMs);
    }

    private static List<String> texts(JsonNode n) {
        List<String> out = new ArrayList<>();
        n.forEach(x -> out.add(x.asText()));
        return out;
    }

    private static Map<String, String> map(JsonNode n) {
        Map<String, String> out = new TreeMap<>();
        n.properties().forEach(e -> out.put(e.getKey(), e.getValue().asText()));
        return out;
    }
}
