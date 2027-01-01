package com.jkbootup.editor.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Who is looking at a document and where their cursors are. Nothing here is stored: a cursor that is lost is replaced by the next one. Entries are
 * leases, so the cursors of a server that died disappear on their own. A cursor names the character to its left, never an index.
 */
public final class PresenceBoard {

    /** {@code anchor} is where a selection began and {@code head} where the cursor is; null means "not in the text". */
    public record Presence(String id, String user, Id anchor, Id head) { }

    /** What to tell others since the last time. */
    public record Delta(List<Presence> changed, List<String> gone) {
        public boolean isEmpty() {
            return changed.isEmpty() && gone.isEmpty();
        }
    }

    private static final class Entry {
        Presence value;
        long seen;
        boolean local;
    }

    private final long leaseMillis;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Set<String> dirty = new LinkedHashSet<>();
    private final Set<String> gone = new LinkedHashSet<>();

    public PresenceBoard(long leaseMillis) {
        this.leaseMillis = leaseMillis;
    }

    public void put(Presence p, boolean local, long now) {
        Entry e = entries.computeIfAbsent(p.id(), k -> new Entry());
        boolean news = !Objects.equals(e.value, p);
        e.value = p;
        e.seen = now;
        e.local = local;
        gone.remove(p.id());
        if (news) dirty.add(p.id());
    }

    public void remove(String id) {
        if (entries.remove(id) == null) return;
        dirty.remove(id);
        gone.add(id);
    }

    /** Entries of other servers must be renewed; our own end with their connection. */
    public void expire(long now) {
        List<String> late = entries.entrySet().stream().filter(e -> !e.getValue().local && now - e.getValue().seen > leaseMillis).map(Map.Entry::getKey).toList();
        late.forEach(this::remove);
    }

    /** However often a cursor moved, only its last place is told. */
    public Delta drain() {
        List<Presence> changed = new ArrayList<>();
        for (String id : dirty) changed.add(entries.get(id).value);
        Delta d = new Delta(changed, List.copyOf(gone));
        dirty.clear();
        gone.clear();
        return d;
    }

    public Collection<Presence> all() {
        return entries.values().stream().map(e -> e.value).toList();
    }

    public List<Presence> local() {
        return entries.values().stream().filter(e -> e.local).map(e -> e.value).toList();
    }
}
