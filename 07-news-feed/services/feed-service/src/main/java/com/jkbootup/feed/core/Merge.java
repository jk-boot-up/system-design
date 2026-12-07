package com.jkbootup.feed.core;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** Merging the pushed timeline with pulled posts: ids newest first (descending), duplicates removed, strictly below the cursor. */
public final class Merge {
    private Merge() {}

    @SafeVarargs
    public static List<Long> newestFirst(Long cursorExclusive, int limit, List<Long>... sources) {
        var all = new TreeSet<Long>(java.util.Comparator.reverseOrder());
        for (List<Long> s : sources) for (Long id : s) if (cursorExclusive == null || id < cursorExclusive) all.add(id);
        List<Long> out = new ArrayList<>(Math.min(limit, all.size()));
        for (Long id : all) {
            if (out.size() == limit) break;
            out.add(id);
        }
        return out;
    }
}
