package com.jkbootup.search.core.index;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One copy of one shard. Changes arrive in the order of the page log and wait in a buffer. A refresh turns the buffer into a new segment and shows it to
 * searches together with the deletions that belong to it, in one step: at no moment is a changed page missing or present twice.
 *
 * <p>There is no write-ahead log here. The page log in the database is the log; a commit remembers how far it was read.
 */
public final class ShardIndex {
    private record Place(Segment segment, int doc) { }

    private final CommitStore store;
    private final MergePolicy policy;
    private final Object writeLock = new Object();
    private final Object mergeLock = new Object();                // one merge at a time; searches and writes go on beside it

    // guarded by writeLock
    private final Map<Long, PageDoc> buffer = new LinkedHashMap<>();   // null value: the page was deleted
    private final Map<Long, Place> places = new HashMap<>();
    private long sequence, committed;
    private Snapshot saved;                                       // what the files on disk hold
    private PriorTable priors = PriorTable.EMPTY;

    private volatile Snapshot snapshot = new Snapshot(List.of(), 0);

    private ShardIndex(CommitStore store, MergePolicy policy) { this.store = store; this.policy = policy; }

    public static ShardIndex inMemory() { return new ShardIndex(null, MergePolicy.standard()); }

    /** Opens the last commit, or starts empty when there is none or when it is damaged. */
    public static ShardIndex open(CommitStore store, MergePolicy policy) {
        ShardIndex index = new ShardIndex(store, policy);
        CommitStore.Commit commit;
        try {
            commit = store.open();
        } catch (CorruptIndexException e) {
            System.getLogger(ShardIndex.class.getName()).log(System.Logger.Level.WARNING, "index is damaged and will be built again: " + e.getMessage());
            store.clear();
            commit = null;
        }
        if (commit != null) {
            List<Snapshot.Part> parts = new ArrayList<>();
            for (CommitStore.Entry e : commit.entries()) {
                parts.add(Snapshot.Part.of(e.segment(), e.dead(), PriorTable.EMPTY));
                for (int d = 0; d < e.segment().pageCount(); d++)
                    if (!Bits.get(e.dead(), d)) index.places.put(e.segment().pageId(d), new Place(e.segment(), d));
            }
            index.sequence = index.committed = commit.sequence();
            index.snapshot = index.saved = new Snapshot(List.copyOf(parts), commit.sequence());
        }
        return index;
    }

    public Snapshot snapshot() { return snapshot; }

    /** Last change taken from the log, searchable or not. */
    public long sequence() { synchronized (writeLock) { return sequence; } }
    public long committed() { synchronized (writeLock) { return committed; } }
    public int buffered() { synchronized (writeLock) { return buffer.size(); } }

    public void put(PageDoc page, long seq) { change(page.pageId(), page, seq); }
    public void delete(long pageId, long seq) { change(pageId, null, seq); }

    private void change(long pageId, PageDoc page, long seq) {
        synchronized (writeLock) {
            if (seq <= sequence) return;                          // seen already: reading the log twice does no harm
            buffer.remove(pageId);
            buffer.put(pageId, page);
            sequence = seq;
        }
    }

    /** Makes all buffered changes searchable. Returns false when there was nothing to do. */
    public boolean refresh() {
        synchronized (writeLock) {
            if (buffer.isEmpty()) return false;
            List<Snapshot.Part> parts = new ArrayList<>(snapshot.parts());
            for (long id : buffer.keySet()) markDead(parts, places.remove(id));
            List<PageDoc> live = buffer.values().stream().filter(p -> p != null).toList();
            if (!live.isEmpty()) {
                Segment s = SegmentWriter.build(live);
                for (int d = 0; d < s.pageCount(); d++) places.put(s.pageId(d), new Place(s, d));
                parts.add(Snapshot.Part.of(s, null, priors));
            }
            parts.removeIf(p -> p.livePages() == 0);
            buffer.clear();
            snapshot = new Snapshot(List.copyOf(parts), sequence);
            return true;
        }
    }

    private static void markDead(List<Snapshot.Part> parts, Place old) {
        if (old == null) return;
        for (int i = 0; i < parts.size(); i++)
            if (parts.get(i).segment() == old.segment()) { parts.set(i, parts.get(i).withDead(old.doc())); return; }
    }

    /** Joins segments if the policy asks for it. Meant for a background thread; the slow part holds no lock that a search or a write needs. */
    public boolean mergeOnce() {
        synchronized (mergeLock) {
            List<Snapshot.Part> chosen = policy.pick(snapshot.parts());
            if (chosen.isEmpty()) return false;
            Segment merged = SegmentWriter.merge(chosen.stream().map(p -> new SegmentWriter.Source(p.segment(), p.dead())).toList());
            synchronized (writeLock) {
                // Pages may have been deleted or replaced while the merge ran. A page counts only if its place is still in one of the old segments.
                long[] dead = null;
                for (int d = 0; d < merged.pageCount(); d++) {
                    long id = merged.pageId(d);
                    Place now = places.get(id);
                    if (now != null && chosen.stream().anyMatch(p -> p.segment() == now.segment())) places.put(id, new Place(merged, d));
                    else dead = Bits.with(dead, d, merged.pageCount());
                }
                List<Snapshot.Part> parts = new ArrayList<>(snapshot.parts());
                parts.removeIf(p -> chosen.stream().anyMatch(c -> c.segment() == p.segment()));
                Snapshot.Part joined = Snapshot.Part.of(merged, dead, priors);
                if (joined.livePages() > 0) parts.addFirst(joined);
                snapshot = new Snapshot(List.copyOf(parts), snapshot.sequence());
            }
            return true;
        }
    }

    /** Refreshes and makes the result durable. After a crash the log is read again from here. */
    public void commit() {
        synchronized (writeLock) {
            refresh();
            if (store == null || snapshot == saved) return;
            store.save(new CommitStore.Commit(sequence, snapshot.parts().stream().map(p -> new CommitStore.Entry(p.segment(), p.dead())).toList()));
            committed = sequence;
            saved = snapshot;
        }
    }

    /** New ranks for all pages. Only the small arrays beside the segments are built again. */
    public void setPriors(PriorTable table) {
        synchronized (writeLock) {
            priors = table;
            snapshot = new Snapshot(snapshot.parts().stream().map(p -> Snapshot.Part.of(p.segment(), p.dead(), table)).toList(), snapshot.sequence());
        }
    }

    public long priorVersion() { synchronized (writeLock) { return priors.version(); } }

    /** The searchable copy of a page. */
    public Optional<PageDoc> page(long pageId) {
        Place at;
        synchronized (writeLock) { at = places.get(pageId); }
        return at == null ? Optional.empty() : Optional.of(at.segment().page(at.doc()));
    }
}
