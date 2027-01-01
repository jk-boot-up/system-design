package com.jkbootup.locks.raft;

import java.util.List;

/** What nodes say to each other. Messages may be lost, delayed, repeated or reordered; no handler relies on more than that. */
public sealed interface Message {
    long term();

    /** With {@code probe}, a question only ("would you vote for me?") that changes nobody's term. */
    record VoteRequest(long term, boolean probe, long lastIndex, long lastTerm) implements Message { }

    record VoteResponse(long term, boolean probe, boolean granted) implements Message { }

    /** Entries after {@code prevIndex}; without entries it is a heartbeat. {@code round} counts heartbeats, to prove leadership for reads. */
    record AppendRequest(long term, long prevIndex, long prevTerm, List<Entry> entries, long commit, long round) implements Message { }

    /** On success {@code index} is the last entry known to match; on refusal it is the place where the leader should try next. */
    record AppendResponse(long term, boolean success, long prevIndex, long index, long round) implements Message { }

    record SnapshotRequest(long term, Snapshot snapshot, long round) implements Message { }

    /** The leader is about to stop: the receiver starts an election at once. */
    record TakeOver(long term) implements Message { }
}
