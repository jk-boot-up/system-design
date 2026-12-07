package com.jkbootup.kvstore.core;

import java.util.ArrayList;
import java.util.List;

/** One version of a value. {@code value == null} is a tombstone (a delete that must still win over older copies). */
public record Versioned(String value, VectorClock clock, long expiresAtMs, long writtenAtMs) {
    public boolean tombstone() {
        return value == null;
    }

    public boolean expired(long nowMs) {
        return expiresAtMs > 0 && expiresAtMs <= nowMs;
    }

    /**
     * Keeps only the versions no other version supersedes: drops any version whose clock is before another's, and
     * duplicates. What remains are siblings (concurrent writes) for the client to merge.
     */
    public static List<Versioned> reconcile(List<Versioned> versions) {
        List<Versioned> kept = new ArrayList<>();
        for (int i = 0; i < versions.size(); i++) {
            boolean superseded = false;
            for (int j = 0; j < versions.size() && !superseded; j++) {
                if (j == i) continue;
                var order = versions.get(i).clock().compare(versions.get(j).clock());
                // Compared by position, not identity: replicas may hold the very same object or equal copies.
                superseded = order == VectorClock.Order.BEFORE || (order == VectorClock.Order.EQUAL && j < i);
            }
            if (!superseded) kept.add(versions.get(i));
        }
        return kept;
    }
}
