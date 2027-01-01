package com.jkbootup.locks.raft;

import java.util.List;

/**
 * Membership is fixed for the life of the cluster.
 *
 * @param electionMinMs a follower that hears no leader for a random time between the two bounds asks for an election. The lower bound must be
 *                      several heartbeats, or one lost packet costs an election; the spread between the bounds keeps two nodes from asking together.
 * @param snapshotEvery entries applied since the last snapshot before a new one is written
 * @param keepTail      entries kept behind a snapshot, so that a node that was away for a moment catches up from the log and not from a snapshot
 */
public record RaftConfig(int id, List<Integer> members, long heartbeatMs, long electionMinMs, long electionMaxMs, int maxBatch,
                         long snapshotEvery, long keepTail) {
    public RaftConfig {
        members = List.copyOf(members);
        if (!members.contains(id)) throw new IllegalArgumentException("node " + id + " is not in " + members);
        if (electionMinMs < 3 * heartbeatMs) throw new IllegalArgumentException("the election timeout must be at least three heartbeats");
        if (electionMaxMs <= electionMinMs) throw new IllegalArgumentException("the election timeouts need a spread");
    }

    public int quorum() {
        return members.size() / 2 + 1;
    }
}
