package com.jkbootup.editor.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A document together with what it has seen: for every site the next counter it expects. An update that comes again is ignored, and one that comes
 * too early waits until what it builds on is here. That gives "the same updates, in any order, any number of times, lead to the same text".
 */
public final class Replica {
    private final SequenceDoc doc;
    private final TreeMap<Integer, Integer> versions;
    private final List<Update> waiting = new ArrayList<>();

    public Replica() {
        this(new SequenceDoc(), Map.of());
    }

    public Replica(SequenceDoc doc, Map<Integer, Integer> versions) {
        this.doc = doc;
        this.versions = new TreeMap<>(versions);
    }

    public SequenceDoc doc() {
        return doc;
    }

    public String text() {
        return doc.text();
    }

    /** The next counter expected from a site. */
    public int next(int site) {
        return versions.getOrDefault(site, 0);
    }

    public Map<Integer, Integer> versions() {
        return Collections.unmodifiableMap(versions);
    }

    public int waiting() {
        return waiting.size();
    }

    public List<Change> receive(Update update) {
        List<Change> changes = new ArrayList<>();
        if (!tryApply(update, changes)) {
            waiting.add(update);
            return changes;
        }
        boolean progress = !waiting.isEmpty();
        while (progress) {
            progress = waiting.removeIf(w -> tryApply(w, changes));
        }
        return changes;
    }

    /** Notes an update that was made here and is in the document already. */
    void markApplied(Update own) {
        if (own.from() != next(own.site())) throw new IllegalStateException("counter " + own.from() + " is not the next of site " + own.site());
        versions.put(own.site(), own.next());
    }

    /** True if the update needs no more attention: applied now, or seen before. */
    private boolean tryApply(Update update, List<Change> changes) {
        int next = next(update.site());
        if (update.next() <= next) return true;
        if (update.from() > next) return false;
        Update fresh = update.startingAt(next);
        if (!Dependencies.of(this).holdsFor(fresh)) return false;
        for (Op op : fresh.ops()) changes.addAll(doc.apply(fresh.site(), op));
        versions.put(fresh.site(), fresh.next());
        return true;
    }
}
