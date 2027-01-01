package com.jkbootup.locks.sim;

import com.jkbootup.locks.raft.Entry;
import com.jkbootup.locks.raft.LogWindow;
import com.jkbootup.locks.raft.RaftNode;
import com.jkbootup.locks.raft.RaftStorage;
import com.jkbootup.locks.raft.Snapshot;

import java.util.ArrayList;
import java.util.List;

/** A disk in memory that forgets on a crash whatever was not synced. With {@code honest = false} it only pretends to sync. */
final class SimStorage implements RaftStorage {
    private final boolean honest;
    private long term;
    private int votedFor = RaftNode.NOBODY;
    private Snapshot snapshot = Snapshot.EMPTY;
    private LogWindow live = new LogWindow();
    private LogWindow durable = new LogWindow();
    private final List<List<Entry>> unsynced = new ArrayList<>();
    private long synced;
    long syncs;

    SimStorage(boolean honest) {
        this.honest = honest;
    }

    void crash() {
        unsynced.clear();
        if (!durable.has(snapshot.lastIndex())) durable.reset(snapshot.lastIndex(), snapshot.lastTerm());      // as the file storage does on start
        live = durable.copy();
        synced = live.lastIndex();
    }

    /** An operator copies the files of another, stopped node. */
    void copyFrom(SimStorage other) {
        term = other.term;
        votedFor = other.votedFor;
        snapshot = other.snapshot;
        durable = other.durable.copy();
        crash();
    }

    @Override
    public long term() {
        return term;
    }

    @Override
    public int votedFor() {
        return votedFor;
    }

    @Override
    public void saveVote(long t, int v) {
        if (t < term || t == term && votedFor != RaftNode.NOBODY && v != votedFor) throw new IllegalStateException("a vote was changed");
        term = t;
        votedFor = v;
    }

    @Override
    public LogWindow log() {
        return live;
    }

    @Override
    public void append(List<Entry> entries) {
        live.append(entries);
        unsynced.add(entries);
        synced = Math.min(synced, entries.getFirst().index() - 1);
    }

    @Override
    public void sync() {
        if (unsynced.isEmpty()) return;
        syncs++;
        if (honest) {
            unsynced.forEach(durable::append);
            unsynced.clear();
        }
        synced = live.lastIndex();
    }

    @Override
    public long syncedIndex() {
        return synced;
    }

    @Override
    public Snapshot snapshot() {
        return snapshot;
    }

    @Override
    public void saveSnapshot(Snapshot s, long dropUpTo) {
        sync();
        snapshot = s;
        live.dropUpTo(dropUpTo);
        if (honest) durable.dropUpTo(dropUpTo);
    }

    @Override
    public void installSnapshot(Snapshot s) {
        snapshot = s;
        if (!live.has(s.lastIndex()) || live.termAt(s.lastIndex()) != s.lastTerm()) live.reset(s.lastIndex(), s.lastTerm());
        durable = live.copy();
        unsynced.clear();
        synced = live.lastIndex();
    }
}
