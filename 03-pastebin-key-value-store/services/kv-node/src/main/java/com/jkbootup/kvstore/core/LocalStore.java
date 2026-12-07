package com.jkbootup.kvstore.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** One node's data: per key, the set of non-superseded versions. Merging a write is atomic per key. */
public final class LocalStore {
    private final ConcurrentHashMap<String, List<Versioned>> data = new ConcurrentHashMap<>();
    private final LongSupplier nowMs;

    public LocalStore(LongSupplier nowMs) {
        this.nowMs = nowMs;
    }

    public void put(String key, Versioned v) {
        data.compute(key, (k, existing) -> {
            List<Versioned> all = new ArrayList<>(existing == null ? List.of() : existing);
            all.add(v);
            return Versioned.reconcile(all);
        });
    }

    public List<Versioned> get(String key) {
        List<Versioned> v = data.get(key);
        if (v == null) return List.of();
        long now = nowMs.getAsLong();
        return v.stream().filter(x -> !x.expired(now)).toList();
    }

    /** Removes versions that have expired (a tombstone is kept: it must outlive the copies it deletes). */
    public int purgeExpired() {
        long now = nowMs.getAsLong();
        int[] removed = {0};
        data.replaceAll((k, vs) -> {
            List<Versioned> kept = vs.stream().filter(x -> !x.expired(now)).toList();
            removed[0] += vs.size() - kept.size();
            return kept;
        });
        data.values().removeIf(List::isEmpty);
        return removed[0];
    }

    public int keyCount() {
        return data.size();
    }
}
