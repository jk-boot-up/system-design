package com.jkbootup.metrics.rules;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.query.Expr;
import com.jkbootup.metrics.query.Parser;
import com.jkbootup.metrics.query.Row;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An alert rule and the state of its alerts. Pure logic: it is told the time and the result of the query.
 *
 * <pre>
 *                condition true            true for "for"
 *   (nothing) ───────────────────► PENDING ─────────────► FIRING ──────────────────────────► RESOLVED ──► (nothing)
 *       ▲                             │                      ▲  false for "keepFiringFor"        │  after 15 min
 *       └─────────────────────────────┘                      └───────── true again: a new alert ─┘  (through PENDING)
 *             false at any evaluation
 * </pre>
 *
 * {@code for} keeps a single bad scrape from waking anybody. {@code keepFiringFor} is the same idea at the other end: a value that
 * dances around its limit makes one alert, not twenty.
 */
public final class AlertRule {
    static final long KEEP_RESOLVED_MS = 15 * 60_000;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*(value|labels\\.([A-Za-z_][A-Za-z0-9_]*))\\s*}}");

    public final String name, expression;
    final Expr expr;
    final long forMs, keepFiringMs;
    private final Map<String, String> labels, annotations;
    private final Map<Labels, Alert> alerts = new TreeMap<>();

    public AlertRule(String name, String expression, long forMs, long keepFiringMs, Map<String, String> labels, Map<String, String> annotations) {
        this.name = name;
        this.expression = expression;
        this.expr = Parser.parse(expression);
        this.forMs = forMs;
        this.keepFiringMs = keepFiringMs;
        this.labels = labels == null ? Map.of() : labels;
        this.annotations = annotations == null ? Map.of() : annotations;
    }

    /** Moves every alert on. {@code rows} is the result of the expression at {@code now}: a row means "true for these labels". */
    public synchronized void evaluate(long now, List<Row> rows) {
        Map<Labels, Double> active = new HashMap<>();
        for (Row r : rows) if (r.has().get(0)) active.put(identity(r.labels()), r.values()[0]);
        active.forEach((id, value) -> {
            Alert a = alerts.get(id);
            boolean fresh = a == null || a.state() == Alert.State.RESOLVED;
            long since = fresh ? now : a.activeSince();
            boolean firing = !fresh && a.state() == Alert.State.FIRING || now - since >= forMs;
            long firedAt = !firing ? 0 : fresh || a.state() != Alert.State.FIRING ? now : a.firedAt();
            alerts.put(id, new Alert(id, fill(id, value), firing ? Alert.State.FIRING : Alert.State.PENDING, since, firedAt, 0, now, value));
        });
        for (Iterator<Alert> it = alerts.values().iterator(); it.hasNext(); ) {
            Alert a = it.next();
            if (active.containsKey(a.labels())) continue;
            switch (a.state()) {
                case PENDING -> it.remove();
                case FIRING -> {
                    if (now - a.lastTrue() >= keepFiringMs)
                        alerts.put(a.labels(), new Alert(a.labels(), a.annotations(), Alert.State.RESOLVED, a.activeSince(), a.firedAt(), now, a.lastTrue(), a.value()));
                }
                case RESOLVED -> {
                    if (now - a.resolvedAt() >= KEEP_RESOLVED_MS) it.remove();
                }
            }
        }
    }

    /**
     * Takes up an alert that was active before a restart. Without this, a server that restarts every ten minutes would never fire a
     * rule with {@code for: 15m}. It comes back as PENDING with its old start, and the next evaluation decides.
     */
    synchronized void restore(Labels id, long activeSince) {
        alerts.putIfAbsent(id, new Alert(id, fill(id, Double.NaN), Alert.State.PENDING, activeSince, 0, 0, activeSince, Double.NaN));
    }

    private Labels identity(Labels series) {
        TreeMap<String, String> m = series.dropName().toMap();
        m.putAll(labels);
        m.put("alertname", name);
        return Labels.of(m);
    }

    private Map<String, String> fill(Labels id, double value) {
        Map<String, String> out = new TreeMap<>();
        annotations.forEach((k, text) -> {
            Matcher m = PLACEHOLDER.matcher(text);
            out.put(k, m.replaceAll(r -> Matcher.quoteReplacement(r.group(2) != null ? id.get(r.group(2)) : short4(value))));
        });
        return out;
    }

    private static String short4(double v) {
        return String.format(java.util.Locale.ROOT, "%.4g", v);
    }

    public synchronized List<Alert> alerts() {
        return List.copyOf(alerts.values());
    }
}
