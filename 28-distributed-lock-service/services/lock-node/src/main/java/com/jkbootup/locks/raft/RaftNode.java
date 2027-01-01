package com.jkbootup.locks.raft;

import com.jkbootup.locks.raft.Message.AppendRequest;
import com.jkbootup.locks.raft.Message.AppendResponse;
import com.jkbootup.locks.raft.Message.SnapshotRequest;
import com.jkbootup.locks.raft.Message.TakeOver;
import com.jkbootup.locks.raft.Message.VoteRequest;
import com.jkbootup.locks.raft.Message.VoteResponse;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * One member of a Raft cluster: leader election, log replication, snapshots and linearizable reads.
 *
 * <p>There are no threads, sockets, files or clocks in here. Whoever owns the node calls {@link #tick}, {@link #receive}, {@link #propose} and
 * {@link #read} from one thread, any number of times, and then {@link #flush} once. That makes the same code run under a real event loop and
 * under a simulator that replays a crash to the microsecond, and it gives group commit for free: everything between two flushes shares one disk
 * write.
 */
public final class RaftNode {
    public enum Role { FOLLOWER, PROBING, CANDIDATE, LEADER }

    public static final int NOBODY = 0;

    public interface Network {
        /** Best effort; the message may never arrive. */
        void send(int to, Message message);
    }

    public interface Listener {
        void applied(Entry entry, Object result);

        /** Everything that was committed when the read was asked for has been applied, and this node was still the leader then. */
        void readReady(long ticket);

        void readFailed(long ticket);

        void roleChanged(Role role, long term, int leader);

        void restored(long index);
    }

    /** What the leader knows about one follower. */
    private static final class Peer {
        final int id;
        long next;                              // the next entry to send
        long match;                             // the last entry known to be on its disk
        long round;                             // the last heartbeat round it answered
        long heardAt;
        long snapshotAt = Long.MIN_VALUE / 2;   // when a snapshot was last sent to it
        boolean searching;                      // the logs disagree: send one batch at a time until they meet

        Peer(int id) {
            this.id = id;
        }
    }

    private record Read(long ticket, long index, long round) { }

    private record Outgoing(int to, Message message) { }

    private final RaftConfig config;
    private final RaftStorage storage;
    private final StateMachine machine;
    private final Network network;
    private final Listener listener;
    private final RandomGenerator random;

    private Role role = Role.FOLLOWER;
    private int leader = NOBODY;
    private long now;
    private long electionAt;
    private long leaderHeardAt;
    private long commit;
    private long applied;

    private final Set<Integer> votes = new HashSet<>();
    private final Map<Integer, Peer> peers = new LinkedHashMap<>();
    private long heartbeatAt;
    private long round;
    private long termStart;                     // index of this leader's marker entry
    private long sentUpTo;
    private boolean beat;
    private final List<Read> reads = new ArrayList<>();         // their round is on its way
    private final List<Read> nextReads = new ArrayList<>();     // they go with the next round
    private final List<Outgoing> afterSync = new ArrayList<>();
    private long elections;
    private long snapshotsSent;

    public RaftNode(RaftConfig config, RaftStorage storage, StateMachine machine, Network network, Listener listener, RandomGenerator random,
                    long now) {
        this.config = config;
        this.storage = storage;
        this.machine = machine;
        this.network = network;
        this.listener = listener;
        this.random = random;
        this.now = now;
        Snapshot s = storage.snapshot();
        if (s.lastIndex() > 0) machine.restore(s.state());
        commit = applied = s.lastIndex();
        leaderHeardAt = now;                    // a node that just started may not help to depose a leader it has not heard yet
        waitForLeader();
    }

    // ---------------------------------------------------------------- what the owner calls

    public void tick(long time) {
        now = time;
        if (role == Role.LEADER) {
            if (now >= heartbeatAt) beat = true;
            // A leader that cannot reach a majority cannot commit anything; it says so instead of letting clients wait for it.
            long heard = 1 + peers.values().stream().filter(p -> now - p.heardAt < config.electionMaxMs()).count();
            if (heard < config.quorum()) follow(storage.term(), NOBODY);
        } else if (now >= electionAt) {
            ask(true);
        }
    }

    /** Appends a command and returns its index, or -1 if this node is not the leader. The command counts only when {@code applied} reports it. */
    public long propose(byte[] command) {
        if (role != Role.LEADER) return -1;
        long index = storage.log().lastIndex() + 1;
        storage.append(List.of(new Entry(index, storage.term(), command)));
        return index;
    }

    /**
     * Asks for a linearizable read without writing to the log. The answer comes through {@code readReady} once a majority has answered a heartbeat
     * that was sent after this call: only then is it certain that no newer leader had committed something this node does not know.
     */
    public boolean read(long ticket) {
        if (role != Role.LEADER) return false;
        // Before its own marker is committed a new leader does not know how far the previous leader had committed.
        nextReads.add(new Read(ticket, Math.max(commit, termStart), 0));
        return true;
    }

    /** Hands leadership to the follower that is furthest ahead, so that a planned restart does not cost an election timeout. */
    public boolean handOver() {
        if (role != Role.LEADER || peers.isEmpty()) return false;
        Peer best = peers.values().stream().max((a, b) -> Long.compare(a.match, b.match)).orElseThrow();
        if (best.match < storage.log().lastIndex()) return false;
        afterSync.add(new Outgoing(best.id, new TakeOver(storage.term())));
        return true;
    }

    /** Sends, writes, commits and applies what the calls since the last flush produced. */
    public void flush() {
        // Followers may write to their disks while the leader writes to its own: the leader counts itself only after its sync below.
        sendNews();
        storage.sync();
        // Votes and acknowledgements are promises. They leave only now that the disk remembers them.
        for (Outgoing o : afterSync) network.send(o.to, o.message);
        afterSync.clear();
        if (role == Role.LEADER) commitWhatAMajorityHas();
        applyCommitted();
        finishReads();
        sendNews();                             // a finished round makes room for the reads that came meanwhile
        if (applied - storage.snapshot().lastIndex() >= config.snapshotEvery()) {
            storage.saveSnapshot(new Snapshot(applied, storage.log().termAt(applied), machine.snapshot()), Math.max(0, applied - config.keepTail()));
        }
    }

    private void sendNews() {
        if (role != Role.LEADER) return;
        // One round at a time. Reads that arrive while it is on its way wait and share the next one, so the more of them there are, the fewer messages
        // each of them costs. If a round gets lost, the next heartbeat takes its place.
        if (!nextReads.isEmpty() && provenRound() >= round) beat = true;
        if (!beat && storage.log().lastIndex() <= sentUpTo) return;
        if (beat) {
            round++;
            heartbeatAt = now + config.heartbeatMs();
            for (Read r : nextReads) reads.add(new Read(r.ticket, r.index, round));
            nextReads.clear();
        }
        for (Peer p : peers.values()) sendTo(p, beat);
        beat = false;
        sentUpTo = storage.log().lastIndex();
    }

    public void receive(long time, int from, Message message) {
        now = time;
        boolean onlyAsking = message instanceof VoteRequest v && v.probe() || message instanceof VoteResponse r && r.probe() && r.granted();
        if (message.term() > storage.term() && !onlyAsking) {
            follow(message.term(), message instanceof AppendRequest || message instanceof SnapshotRequest ? from : NOBODY);
        }
        switch (message) {
            case VoteRequest m -> onVoteRequest(from, m);
            case VoteResponse m -> onVoteResponse(from, m);
            case AppendRequest m -> onAppend(from, m);
            case AppendResponse m -> onAppendResponse(from, m);
            case SnapshotRequest m -> onSnapshot(from, m);
            case TakeOver m -> {
                if (m.term() == storage.term() && role != Role.LEADER) ask(false);
            }
        }
    }

    // ---------------------------------------------------------------- election

    private void waitForLeader() {
        electionAt = now + random.nextLong(config.electionMinMs(), config.electionMaxMs());
    }

    private void follow(long term, int newLeader) {
        if (term > storage.term()) storage.saveVote(term, NOBODY);
        boolean changed = role != Role.FOLLOWER || leader != newLeader;
        if (role == Role.LEADER) {
            waitForLeader();
            List<Read> lost = new ArrayList<>(reads);
            lost.addAll(nextReads);
            reads.clear();
            nextReads.clear();
            lost.forEach(r -> listener.readFailed(r.ticket));
        }
        role = Role.FOLLOWER;
        leader = newLeader;
        beat = false;
        if (changed) listener.roleChanged(role, storage.term(), leader);
    }

    /**
     * Asks the others for their vote. First only as a question: a node that was cut off would otherwise come back with a high term and depose a healthy
     * leader. The real election follows when a majority says it would vote.
     */
    private void ask(boolean probe) {
        waitForLeader();
        votes.clear();
        votes.add(config.id());
        leader = NOBODY;
        if (probe) {
            role = Role.PROBING;
        } else {
            role = Role.CANDIDATE;
            elections++;
            storage.saveVote(storage.term() + 1, config.id());
        }
        listener.roleChanged(role, storage.term(), NOBODY);
        long term = probe ? storage.term() + 1 : storage.term();
        for (int m : config.members()) {
            if (m != config.id()) afterSync.add(new Outgoing(m, new VoteRequest(term, probe, storage.log().lastIndex(), storage.log().lastTerm())));
        }
        countVotes();
    }

    private void onVoteRequest(int from, VoteRequest m) {
        LogWindow log = storage.log();
        // A log is as good as ours if its last entry is from a later term, or from the same term and not shorter. A majority holds every committed
        // entry, so whoever wins a majority of such votes holds them all too.
        boolean complete = m.lastTerm() > log.lastTerm() || m.lastTerm() == log.lastTerm() && m.lastIndex() >= log.lastIndex();
        boolean granted;
        if (m.probe()) {
            boolean leaderIsFine = role == Role.LEADER || now - leaderHeardAt < config.electionMinMs();
            granted = m.term() > storage.term() && complete && !leaderIsFine;
        } else {
            granted = m.term() == storage.term() && complete && role != Role.LEADER
                    && (storage.votedFor() == NOBODY || storage.votedFor() == from);
            if (granted) {
                if (storage.votedFor() == NOBODY) storage.saveVote(storage.term(), from);
                waitForLeader();
            }
        }
        afterSync.add(new Outgoing(from, new VoteResponse(granted ? m.term() : storage.term(), m.probe(), granted)));
    }

    private void onVoteResponse(int from, VoteResponse m) {
        boolean mine = m.probe() ? role == Role.PROBING && m.term() == storage.term() + 1 : role == Role.CANDIDATE && m.term() == storage.term();
        if (!mine || !m.granted()) return;
        votes.add(from);
        countVotes();
    }

    private void countVotes() {
        if (votes.size() < config.quorum()) return;
        if (role == Role.PROBING) ask(false);
        else if (role == Role.CANDIDATE) lead();
    }

    private void lead() {
        role = Role.LEADER;
        leader = config.id();
        peers.clear();
        for (int m : config.members()) {
            if (m == config.id()) continue;
            Peer p = new Peer(m);
            p.next = storage.log().lastIndex() + 1;
            p.heardAt = now;
            peers.put(m, p);
        }
        round = 0;
        // Entries of earlier terms are never committed by counting copies: a majority may hold one and a later leader may still replace it. An
        // entry of this term settles them all, so the leader writes one at once and does not wait for a client.
        termStart = storage.log().lastIndex() + 1;
        storage.append(List.of(new Entry(termStart, storage.term(), Entry.NOTHING)));
        beat = true;
        listener.roleChanged(role, storage.term(), leader);
    }

    // ---------------------------------------------------------------- replication, on the leader

    private void sendTo(Peer p, boolean heartbeat) {
        LogWindow log = storage.log();
        if (p.next <= log.base()) {
            Snapshot s = storage.snapshot();
            if (now - p.snapshotAt >= config.electionMinMs()) {
                p.snapshotAt = now;
                snapshotsSent++;
                network.send(p.id, new SnapshotRequest(storage.term(), s, round));
            } else if (heartbeat) {     // the snapshot is on its way; keep the follower from starting an election meanwhile
                network.send(p.id, new AppendRequest(storage.term(), 0, 0, List.of(), 0, round));
            }
            return;
        }
        if (p.searching && !heartbeat) return;
        List<Entry> batch = log.from(p.next, config.maxBatch());
        if (batch.isEmpty() && !heartbeat) return;
        network.send(p.id, new AppendRequest(storage.term(), p.next - 1, log.termAt(p.next - 1), batch, commit, round));
        // Do not wait for the answer before sending the next batch. If one is lost, the follower refuses the one after it.
        if (!p.searching) p.next += batch.size();
    }

    private void onAppendResponse(int from, AppendResponse m) {
        if (role != Role.LEADER || m.term() != storage.term()) return;
        Peer p = peers.get(from);
        p.heardAt = now;
        p.round = Math.max(p.round, m.round());         // a refusal also proves that it still follows this leader
        if (m.success()) {
            p.match = Math.max(p.match, m.index());
            if (p.next <= p.match || p.searching && m.prevIndex() == p.next - 1) {
                p.next = p.match + 1;
                p.searching = false;
            }
            if (p.next <= storage.log().lastIndex() && p.next > storage.log().base()) sendTo(p, false);
        } else {
            if (p.searching && m.prevIndex() != p.next - 1) return;         // an answer to an older batch
            p.searching = true;
            p.next = Math.max(p.match + 1, Math.min(m.index(), p.next));
            sendTo(p, true);
        }
    }

    private void commitWhatAMajorityHas() {
        long[] match = new long[config.members().size()];
        int i = 0;
        match[i++] = storage.syncedIndex();
        for (Peer p : peers.values()) match[i++] = p.match;
        Arrays.sort(match);
        long candidate = match[match.length - config.quorum()];
        if (candidate > commit && storage.log().termAt(candidate) == storage.term()) commit = candidate;
    }

    private void finishReads() {
        if (reads.isEmpty() || role != Role.LEADER) return;
        long proven = provenRound();
        List<Read> ready = reads.stream().filter(r -> r.round <= proven && r.index <= applied).toList();
        reads.removeAll(ready);
        ready.forEach(r -> listener.readReady(r.ticket));
    }

    /** The latest round that a majority, this leader included, has answered. */
    private long provenRound() {
        long[] rounds = new long[config.members().size()];
        int i = 0;
        rounds[i++] = Long.MAX_VALUE;
        for (Peer p : peers.values()) rounds[i++] = p.round;
        Arrays.sort(rounds);
        return rounds[rounds.length - config.quorum()];
    }

    // ---------------------------------------------------------------- replication, on a follower

    private boolean refuseOldLeader(int from, long term, long prevIndex, long atRound) {
        if (term == storage.term()) {
            if (role == Role.LEADER) throw new IllegalStateException("two leaders in term " + term);
            leaderHeardAt = now;
            waitForLeader();
            if (role != Role.FOLLOWER || leader != from) follow(term, from);
            return false;
        }
        afterSync.add(new Outgoing(from, new AppendResponse(storage.term(), false, prevIndex, 0, atRound)));
        return true;
    }

    private void onAppend(int from, AppendRequest m) {
        if (refuseOldLeader(from, m.term(), m.prevIndex(), m.round())) return;
        LogWindow log = storage.log();
        long settled = Math.max(log.base(), storage.snapshot().lastIndex());
        if (m.prevIndex() > log.lastIndex()) {
            refuse(from, m, log.lastIndex() + 1);
            return;
        }
        if (m.prevIndex() > settled && log.termAt(m.prevIndex()) != m.prevTerm()) {
            // Skip the whole conflicting term in one step instead of walking back one entry per round trip.
            long term = log.termAt(m.prevIndex());
            long start = m.prevIndex();
            while (start - 1 > settled && log.termAt(start - 1) == term) start--;
            refuse(from, m, start);
            return;
        }
        for (int i = 0; i < m.entries().size(); i++) {
            Entry e = m.entries().get(i);
            if (e.index() <= settled) continue;                                                     // part of a snapshot, so already committed
            if (e.index() <= log.lastIndex() && log.termAt(e.index()) == e.term()) continue;        // already here: a repeated message
            if (e.index() <= commit) throw new IllegalStateException("asked to replace committed entry " + e.index());
            storage.append(m.entries().subList(i, m.entries().size()));
            break;
        }
        long match = m.prevIndex() + m.entries().size();
        commit = Math.max(commit, Math.min(m.commit(), match));
        afterSync.add(new Outgoing(from, new AppendResponse(storage.term(), true, m.prevIndex(), match, m.round())));
    }

    private void refuse(int from, AppendRequest m, long tryNext) {
        afterSync.add(new Outgoing(from, new AppendResponse(storage.term(), false, m.prevIndex(), tryNext, m.round())));
    }

    private void onSnapshot(int from, SnapshotRequest m) {
        if (refuseOldLeader(from, m.term(), 0, m.round())) return;
        Snapshot s = m.snapshot();
        if (s.lastIndex() > commit) {
            storage.installSnapshot(s);
            machine.restore(s.state());
            commit = applied = s.lastIndex();
            listener.restored(applied);
        }
        afterSync.add(new Outgoing(from, new AppendResponse(storage.term(), true, 0, Math.max(s.lastIndex(), 0), m.round())));
    }

    private void applyCommitted() {
        while (applied < commit) {
            Entry e = storage.log().entry(++applied);
            listener.applied(e, e.isMarker() ? null : machine.apply(e.index(), e.command()));
        }
    }

    // ---------------------------------------------------------------- what others may look at

    public Role role() {
        return role;
    }

    public int leader() {
        return leader;
    }

    public long term() {
        return storage.term();
    }

    /** Heartbeat rounds begun in this term. */
    public long rounds() {
        return round;
    }

    public long commitIndex() {
        return commit;
    }

    public long appliedIndex() {
        return applied;
    }

    public long lastIndex() {
        return storage.log().lastIndex();
    }

    public long snapshotIndex() {
        return storage.snapshot().lastIndex();
    }

    public long elections() {
        return elections;
    }

    public long snapshotsSent() {
        return snapshotsSent;
    }

    /** How many entries each follower is behind; empty on a node that does not lead. */
    public Map<Integer, Long> followerLag() {
        Map<Integer, Long> lag = new LinkedHashMap<>();
        if (role == Role.LEADER) peers.values().forEach(p -> lag.put(p.id, storage.log().lastIndex() - p.match));
        return lag;
    }
}
