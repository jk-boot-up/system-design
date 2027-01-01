package com.jkbootup.metrics.rules;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Matcher;
import com.jkbootup.metrics.model.Points;
import com.jkbootup.metrics.model.Stale;
import com.jkbootup.metrics.query.Engine;
import com.jkbootup.metrics.query.Expr;
import com.jkbootup.metrics.query.Parser;
import com.jkbootup.metrics.query.Row;
import com.jkbootup.metrics.query.Value;
import com.jkbootup.metrics.storage.Head;
import com.jkbootup.metrics.storage.Tsdb;
import com.jkbootup.metrics.storage.Want;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Evaluates recording and alert rules in the order they are written, so that an alert can use a recording rule above it. */
public final class RuleEngine {
    /** The start of every active alert is stored as a series of this name: the store is the memory of the rules across restarts. */
    public static final String SINCE = "alert_active_since_seconds";
    private static final long RESTORE_MS = 60 * 60_000;

    /** A recording rule stores the result of a query under a new name, so a costly query runs once per interval, not once per viewer. */
    public static final class Recording {
        final String name;
        final Expr expr;
        public final String expression;
        private Set<Labels> before = new HashSet<>();

        public Recording(String name, String expression) {
            this.name = name;
            this.expression = expression;
            this.expr = Parser.parse(expression);
        }

        public String name() {
            return name;
        }
    }

    private final Tsdb db;
    private final Engine engine;
    private final List<Recording> recordings;
    private final List<AlertRule> alertRules;
    private final Map<String, String> errors = new HashMap<>();
    private Set<Labels> sinceBefore = new HashSet<>();

    public RuleEngine(Tsdb db, Engine engine, List<Recording> recordings, List<AlertRule> alertRules) {
        this.db = db;
        this.engine = engine;
        this.recordings = recordings;
        this.alertRules = alertRules;
    }

    public void restore(long now) {
        db.select(List.of(Matcher.eq(Labels.NAME, SINCE)), now - RESTORE_MS, now, Want.VALUES, 0, 1_000_000).forEach((labels, points) -> {
            double since = points.value(points.size() - 1);
            if (Stale.is(since)) return;                             // it had ended before we stopped
            for (AlertRule r : alertRules) if (r.name.equals(labels.get("alertname"))) r.restore(labels.dropName(), Math.round(since * 1000));
            sinceBefore.add(labels);
        });
    }

    /** One round. A rule that fails keeps its alerts as they are: "I could not look" is not the same as "all is well". */
    public synchronized void evaluate(long now) throws IOException {
        for (Recording r : recordings) {
            List<Row> rows = run(r.name, r.expr, now);
            if (rows == null) continue;
            Head.Batch batch = new Head.Batch();
            Set<Labels> seen = new HashSet<>();
            for (Row row : rows) {
                Labels l = row.labels().with(Labels.NAME, r.name);
                if (row.has().get(0) && seen.add(l)) batch.add(l, now, row.values()[0]);
            }
            r.before = endMissing(batch, r.before, seen, now);
            db.append(batch);
        }
        Head.Batch batch = new Head.Batch();
        Set<Labels> seen = new HashSet<>();
        for (AlertRule r : alertRules) {
            List<Row> rows = run(r.name, r.expr, now);
            if (rows != null) r.evaluate(now, rows);
            for (Alert a : r.alerts()) {
                if (a.state() == Alert.State.RESOLVED) continue;
                Labels l = a.labels().with(Labels.NAME, SINCE);
                if (seen.add(l)) batch.add(l, now, a.activeSince() / 1000.0);
            }
        }
        sinceBefore = endMissing(batch, sinceBefore, seen, now);
        db.append(batch);
    }

    private static Set<Labels> endMissing(Head.Batch batch, Set<Labels> before, Set<Labels> now, long time) {
        for (Labels l : before) if (!now.contains(l)) batch.add(l, time, Stale.VALUE);
        return now;
    }

    private List<Row> run(String name, Expr expr, long now) {
        try {
            Value v = engine.instant(expr, now).value();
            errors.remove(name);
            return switch (v) {
                case Value.Vector x -> x.rows();
                case Value.Scalar s -> List.of(new Row(Labels.EMPTY, s.values(), BitSet.valueOf(new long[]{1})));
            };
        } catch (RuntimeException e) {
            errors.put(name, String.valueOf(e.getMessage()));
            return null;
        }
    }

    public List<Recording> recordings() {
        return recordings;
    }

    public List<AlertRule> alertRules() {
        return alertRules;
    }

    public synchronized Map<String, String> errors() {
        return Map.copyOf(errors);
    }

    public List<Alert> alerts() {
        List<Alert> out = new ArrayList<>();
        for (AlertRule r : alertRules) out.addAll(r.alerts());
        return out;
    }
}
