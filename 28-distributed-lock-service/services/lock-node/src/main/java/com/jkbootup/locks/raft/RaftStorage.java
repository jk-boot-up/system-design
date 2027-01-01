package com.jkbootup.locks.raft;

import java.util.List;

/**
 * What must survive a crash. {@link #append} may stay in memory until {@link #sync}; the other writes are durable when they return.
 */
public interface RaftStorage {
    long term();

    int votedFor();

    void saveVote(long term, int votedFor);

    LogWindow log();

    /** Adds entries. If the first one is not directly after the last entry, everything from its index on is replaced. */
    void append(List<Entry> entries);

    void sync();

    /** The last index that {@link #sync} made durable. */
    long syncedIndex();

    Snapshot snapshot();

    /** Keeps the snapshot and forgets log entries up to {@code dropUpTo}. */
    void saveSnapshot(Snapshot snapshot, long dropUpTo);

    /** Takes over a snapshot from the leader. Entries after it survive only if the log agrees with the snapshot's last entry. */
    void installSnapshot(Snapshot snapshot);
}
