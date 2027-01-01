package com.jkbootup.metrics.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * The identity of a series: name/value pairs, sorted by name, the metric name stored under {@code __name__}.
 * Kept as one flat array because a node holds one of these per series: a Map would cost about four times the memory.
 */
public final class Labels implements Comparable<Labels> {
    public static final String NAME = "__name__";
    public static final Labels EMPTY = new Labels(new String[0]);

    private final String[] pairs;
    private final int hash;

    private Labels(String[] sortedPairs) {
        this.pairs = sortedPairs;
        this.hash = Arrays.hashCode(sortedPairs);
    }

    /** An empty value means "this label is absent", so {@code env=""} and no env at all are the same series. */
    public static Labels of(Map<String, String> map) {
        List<String> flat = new ArrayList<>(map.size() * 2);
        new TreeMap<>(map).forEach((k, v) -> {
            if (v != null && !v.isEmpty()) {
                flat.add(k);
                flat.add(v);
            }
        });
        return flat.isEmpty() ? EMPTY : new Labels(flat.toArray(String[]::new));
    }

    public static Labels of(String... pairs) {
        if (pairs.length % 2 != 0) throw new IllegalArgumentException("labels come in pairs");
        Map<String, String> m = new TreeMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return of(m);
    }

    public int size() {
        return pairs.length / 2;
    }

    public String name(int i) {
        return pairs[2 * i];
    }

    public String value(int i) {
        return pairs[2 * i + 1];
    }

    /** The value, or an empty string: an absent label compares like an empty one. */
    public String get(String name) {
        for (int i = 0; i < pairs.length; i += 2) if (pairs[i].equals(name)) return pairs[i + 1];
        return "";
    }

    public String metric() {
        return get(NAME);
    }

    public Labels keep(Collection<String> names) {
        return filter(names::contains);
    }

    public Labels drop(Collection<String> names) {
        return filter(n -> !names.contains(n));
    }

    public Labels dropName() {
        return filter(n -> !n.equals(NAME));
    }

    private Labels filter(Predicate<String> keep) {
        List<String> flat = new ArrayList<>(pairs.length);
        for (int i = 0; i < pairs.length; i += 2) {
            if (keep.test(pairs[i])) {
                flat.add(pairs[i]);
                flat.add(pairs[i + 1]);
            }
        }
        return flat.size() == pairs.length ? this : flat.isEmpty() ? EMPTY : new Labels(flat.toArray(String[]::new));
    }

    public Labels with(String name, String value) {
        Map<String, String> m = toMap();
        m.put(name, value);
        return of(m);
    }

    public TreeMap<String, String> toMap() {
        TreeMap<String, String> m = new TreeMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Labels l && hash == l.hash && Arrays.equals(pairs, l.pairs);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public int compareTo(Labels o) {
        return Arrays.compare(pairs, o.pairs);
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder(metric()).append('{');
        String sep = "";
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i].equals(NAME)) continue;
            b.append(sep).append(pairs[i]).append("=\"").append(pairs[i + 1]).append('"');
            sep = ", ";
        }
        return b.append('}').toString();
    }
}
