package com.jkbootup.metrics.index;

import com.jkbootup.metrics.model.Labels;

import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The growing index of the head. Numbers are given out in growing order, so adding a series only appends to its lists.
 * One writer at a time (the append lock of the head); readers need no lock: a list publishes its length after its content.
 */
public final class MemIndex implements LabelIndex {
    private final Map<String, Map<String, IdList>> byName = new ConcurrentHashMap<>();
    private final IdList all = new IdList();

    /** A growing list of ints that one thread appends to while others read a consistent prefix. */
    private static final class IdList {
        private volatile int[] ids = new int[2];
        private volatile int size;

        void add(int id) {
            int n = size;
            if (n > 0 && ids[n - 1] >= id) throw new IllegalArgumentException("series numbers must grow");
            if (n == ids.length) ids = Arrays.copyOf(ids, n + (n >> 1) + 1);
            ids[n] = id;
            size = n + 1;
        }

        int[] snapshot() {
            int n = size;                                            // the length first: the array is never shorter than an older length
            return Arrays.copyOf(ids, n);
        }
    }

    public void add(int id, Labels labels) {
        for (int i = 0; i < labels.size(); i++)
            byName.computeIfAbsent(labels.name(i), n -> new ConcurrentHashMap<>()).computeIfAbsent(labels.value(i), v -> new IdList()).add(id);
        all.add(id);
    }

    @Override
    public Collection<String> labelNames() {
        return byName.keySet();
    }

    @Override
    public Collection<String> labelValues(String name) {
        return byName.getOrDefault(name, Map.of()).keySet();
    }

    @Override
    public int[] postings(String name, String value) {
        IdList l = byName.getOrDefault(name, Map.of()).get(value);
        return l == null ? Postings.NONE : l.snapshot();
    }

    @Override
    public int[] all() {
        return all.snapshot();
    }

    /** Series per value of a label: "which metric is eating the memory" is this call for {@code __name__}. */
    public TreeMap<String, Integer> countsByValue(String name) {
        TreeMap<String, Integer> out = new TreeMap<>();
        byName.getOrDefault(name, Map.of()).forEach((v, l) -> out.put(v, l.size));
        return out;
    }
}
