package com.jkbootup.editor.core;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Checks that every character an update names exists: in the document, or in text that was accepted a moment ago and is not applied yet. The server
 * asks before it stores an update, because what is in the log must be applicable for ever.
 */
final class Dependencies {
    private final SequenceDoc doc;
    private final Map<Integer, TreeMap<Integer, Integer>> accepted = new HashMap<>();   // site → start → end

    private Dependencies(SequenceDoc doc) {
        this.doc = doc;
    }

    static Dependencies of(Replica replica) {
        return new Dependencies(replica.doc());
    }

    /** Also remembers the text of the update, so that a later one may build on it. */
    boolean holdsFor(Update update) {
        for (Op op : update.ops()) {
            switch (op) {
                case Op.Insert in -> {
                    if (!known(in.parent().site(), in.parent().counter(), 1)) return false;
                    if (in.parent().equals(Id.ROOT) && in.side() == Side.LEFT) return false;
                    accepted.computeIfAbsent(update.site(), s -> new TreeMap<>()).put(in.counter(), in.next());
                }
                case Op.Delete del -> {
                    for (Op.Range r : del.ranges()) if (r.site() == Id.ROOT.site() || !known(r.site(), r.start(), r.length())) return false;
                }
            }
        }
        return true;
    }

    private boolean known(int site, int start, int length) {
        int at = start;
        while (at < start + length) {
            int n = doc.knownFrom(site, at);
            if (n == 0) n = acceptedFrom(site, at);
            if (n == 0) return false;
            at += n;
        }
        return true;
    }

    private int acceptedFrom(int site, int counter) {
        var ranges = accepted.get(site);
        var e = ranges == null ? null : ranges.floorEntry(counter);
        return e == null ? 0 : Math.max(0, e.getValue() - counter);
    }
}
