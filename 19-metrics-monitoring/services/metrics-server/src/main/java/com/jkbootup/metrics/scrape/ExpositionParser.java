package com.jkbootup.metrics.scrape;

import com.jkbootup.metrics.model.Labels;

import java.util.TreeMap;

/**
 * Reads the text format in which programs expose their metrics:
 *
 * <pre>
 *   # TYPE http_requests_total counter
 *   http_requests_total{route="/cart",code="200"} 1027 1767225600000
 * </pre>
 *
 * The text before the value identifies a series and is the same on every scrape, so it is handed over as it is: the scraper looks it
 * up in its cache and parses the labels only when the series is new.
 */
public final class ExpositionParser {
    public interface Sink {
        /** {@code time} is {@link Long#MIN_VALUE} when the line has none. */
        void sample(String series, double value, long time);
    }

    public static final class BadExposition extends RuntimeException {
        BadExposition(int line, String what) {
            super("line " + line + ": " + what);
        }
    }

    private ExpositionParser() {
    }

    public static int parse(String text, Sink sink) {
        int samples = 0, line = 0;
        for (int at = 0; at < text.length(); ) {
            int end = text.indexOf('\n', at);
            if (end < 0) end = text.length();
            line++;
            int from = at, to = end;
            at = end + 1;
            while (from < to && text.charAt(from) <= ' ') from++;
            while (to > from && text.charAt(to - 1) <= ' ') to--;
            if (from == to || text.charAt(from) == '#') continue;
            int split = endOfSeries(text, from, to, line);
            int v = split;
            while (v < to && text.charAt(v) <= ' ') v++;
            int vEnd = v;
            while (vEnd < to && text.charAt(vEnd) > ' ') vEnd++;
            if (v == vEnd) throw new BadExposition(line, "no value");
            long time = Long.MIN_VALUE;
            try {
                if (vEnd < to) time = Long.parseLong(text.substring(vEnd, to).trim());
                sink.sample(text.substring(from, split), number(text.substring(v, vEnd)), time);
            } catch (NumberFormatException e) {
                throw new BadExposition(line, "not a number: " + text.substring(v, to));
            }
            samples++;
        }
        return samples;
    }

    private static int endOfSeries(String s, int from, int to, int line) {
        int i = from;
        while (i < to && s.charAt(i) != '{' && s.charAt(i) > ' ') i++;
        int brace = i;
        while (brace < to && s.charAt(brace) == ' ') brace++;
        if (brace == to || s.charAt(brace) != '{') return i;
        boolean quoted = false;
        for (i = brace + 1; i < to; i++) {
            char c = s.charAt(i);
            if (quoted && c == '\\') i++;
            else if (c == '"') quoted = !quoted;
            else if (c == '}' && !quoted) return i + 1;
        }
        throw new BadExposition(line, "the labels are not closed");
    }

    static double number(String s) {
        return switch (s) {
            case "+Inf", "Inf" -> Double.POSITIVE_INFINITY;
            case "-Inf" -> Double.NEGATIVE_INFINITY;
            case "NaN" -> Double.NaN;
            default -> Double.parseDouble(s);
        };
    }

    /** Parses {@code name{a="b"}}. */
    public static TreeMap<String, String> labels(String series) {
        TreeMap<String, String> out = new TreeMap<>();
        int open = series.indexOf('{');
        String name = (open < 0 ? series : series.substring(0, open)).trim();
        if (!validName(name, true)) throw new BadExposition(0, "bad metric name '" + name + "'");
        out.put(Labels.NAME, name);
        if (open < 0) return out;
        int i = open + 1, end = series.lastIndexOf('}');
        while (true) {
            while (i < end && (series.charAt(i) == ' ' || series.charAt(i) == ',')) i++;
            if (i >= end) return out;
            int eq = series.indexOf('=', i);
            if (eq < 0) throw new BadExposition(0, "bad labels in " + series);
            String label = series.substring(i, eq).trim();
            if (!validName(label, false)) throw new BadExposition(0, "bad label name '" + label + "'");
            i = eq + 1;
            while (i < end && series.charAt(i) == ' ') i++;
            if (i >= end || series.charAt(i) != '"') throw new BadExposition(0, "the value of label '" + label + "' has no quotes");
            StringBuilder v = new StringBuilder();
            for (i++; i < end && series.charAt(i) != '"'; i++) {
                char c = series.charAt(i);
                if (c == '\\') {
                    c = series.charAt(++i);
                    v.append(c == 'n' ? '\n' : c);
                } else v.append(c);
            }
            i++;
            if (out.put(label, v.toString()) != null) throw new BadExposition(0, "label '" + label + "' appears twice");
        }
    }

    private static boolean validName(String s, boolean metric) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_' || c == ':' && metric || c >= '0' && c <= '9' && i > 0;
            if (!ok) return false;
        }
        return true;
    }
}
