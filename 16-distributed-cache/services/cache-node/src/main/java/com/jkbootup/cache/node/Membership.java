package com.jkbootup.cache.node;

import com.jkbootup.cache.cluster.ClusterMap;
import com.jkbootup.cache.cluster.NodeInfo;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Who is in the cluster: failure detection, and agreement on the next cluster map. A pure state machine. Time and messages come in,
 * messages go out, and nothing here opens a socket or reads a clock, so a test can run thousands of partitions in one second.
 *
 * <p><b>Agreement.</b> A few nodes are voters. A change of the map needs the votes of a majority of them, a voter votes once per epoch,
 * and only for a proposal that starts from the map it holds itself. Two majorities share at least one voter, so one epoch never has two
 * maps, and a group that is cut off from the majority cannot change anything.
 *
 * <p><b>Fencing.</b> A node that has been cut off must stop answering before the others give its keys away. It counts a voter's silence
 * from the moment it <em>sent</em> the ping that was answered last; the voter counts from the moment that ping arrived, which is later.
 * With fenceAfter below suspectAfter the node is therefore silent before a majority can remove it. Two rules make that hold in every
 * order of messages: a voter never agrees to a map without a node that it has just heard, and after it has agreed to a map without a
 * node, it does not confirm that node until the vote is over. One shared voter is enough to keep both majorities honest.
 */
public final class Membership {
    public record Settings(long pingEvery, long suspectAfter, long fenceAfter, long proposalTimeout, long stagger) {
        public static final Settings DEFAULT = new Settings(250, 1000, 800, 400, 300);

        public Settings {
            if (fenceAfter >= suspectAfter) throw new IllegalArgumentException("a node must fence itself before others give up on it");
        }
    }

    public sealed interface Message {
        NodeInfo from();
    }

    public record Ping(NodeInfo from, long sentAt, boolean leaving, ClusterMap map) implements Message {
    }

    public record Pong(NodeInfo from, long echoOfSentAt, boolean leaving, ClusterMap map) implements Message {
    }

    public record Propose(NodeInfo from, long baseEpoch, ClusterMap map) implements Message {
    }

    public record Vote(NodeInfo from, long epoch, boolean granted, long highestVoted) implements Message {
    }

    /** @param to an address, because before the first contact nobody knows the incarnation behind it */
    public record Outgoing(Address to, Message message) {
    }

    public record Address(String id, String host, int port) {
        static Address of(NodeInfo n) {
            return new Address(n.id(), n.host(), n.port());
        }
    }

    private static final class Peer {
        NodeInfo info;
        long heardAt;
        boolean leaving;
    }

    private record Proposal(ClusterMap map, long at, java.util.Set<String> votes, java.util.Set<String> refusals) {
    }

    /** What an unanswered echo looks like: older than any clock. */
    private static final long NOT_CONFIRMED = Long.MIN_VALUE / 2;
    private static final long RETRY = 100;

    private final NodeInfo self;
    private final List<Address> voters;
    private final Settings settings;
    private final boolean voter;
    private final long startedAt;
    private final Map<String, Peer> peers = new HashMap<>();
    private final Map<String, Long> ackedAt = new HashMap<>();      // voter -> when we sent the ping that it answered last
    private final java.util.function.LongSupplier wallSeconds;

    private ClusterMap map = ClusterMap.NONE;
    private long mapAt;
    private long votedEpoch;
    private ClusterMap votedFor = ClusterMap.NONE;
    private long votedAt;
    private long nextTry;
    private long lastPing = Long.MIN_VALUE / 2;
    private long differentSince = -1;
    private Proposal proposal;
    private boolean leaving;

    public Membership(NodeInfo self, List<Address> voters, Settings settings, long now, java.util.function.LongSupplier wallSeconds) {
        this.self = self;
        this.voters = voters;
        this.settings = settings;
        this.voter = voters.stream().anyMatch(v -> v.id().equals(self.id()));
        this.startedAt = now;
        this.wallSeconds = wallSeconds;
    }

    // ---------- input ----------

    public List<Outgoing> tick(long now) {
        List<Outgoing> out = new ArrayList<>();
        if (proposal != null && now - proposal.at > settings.proposalTimeout) proposal = null;
        if (voter) considerProposal(now, out);
        if (now - lastPing >= settings.pingEvery) pingAll(now, out);
        return out;
    }

    public List<Outgoing> receive(long now, Message m) {
        List<Outgoing> out = new ArrayList<>();
        switch (m) {
            case Ping p -> {
                heard(now, p.from, p.leaving);
                adopt(now, p.map);
                out.add(new Outgoing(Address.of(p.from), new Pong(self, mayConfirm(now, p.from) ? p.sentAt : NOT_CONFIRMED, leaving, map)));
            }
            case Pong p -> {
                heard(now, p.from, p.leaving);
                adopt(now, p.map);
                ackedAt.merge(p.from.id(), p.echoOfSentAt, Math::max);
            }
            case Propose p -> {
                heard(now, p.from, false);
                boolean yes = voter && agree(now, p);
                if (yes) vote(now, p.map);
                out.add(new Outgoing(Address.of(p.from), new Vote(self, p.map.epoch(), yes, votedEpoch)));
            }
            case Vote v -> {
                votedEpoch = Math.max(votedEpoch, v.highestVoted);      // so that our next try is not too low again
                if (proposal != null && v.epoch == proposal.map.epoch()) {
                    (v.granted ? proposal.votes : proposal.refusals).add(v.from.id());
                    decide(now, out);
                    // Often a voter just needs a moment longer to notice the same silence. Ask again soon instead of waiting for the timeout.
                    if (proposal != null && proposal.refusals.size() > voters.size() - majority()) {
                        proposal = null;
                        nextTry = now + RETRY;
                    }
                }
            }
        }
        return out;
    }

    /** From now on others see this node as going away: they take it off the map at once instead of waiting for its silence. */
    public List<Outgoing> leave(long now) {
        leaving = true;
        List<Outgoing> out = new ArrayList<>();
        pingAll(now, out);
        return out;
    }

    private void vote(long now, ClusterMap next) {
        votedEpoch = next.epoch();
        votedFor = next;
        votedAt = now;
    }

    /** Not while a map without this node may still win with our vote. The proposer gives up after the timeout, so then it is over. */
    private boolean mayConfirm(long now, NodeInfo node) {
        return votedFor.contains(node) || votedFor.epoch() <= map.epoch() || now - votedAt > settings.proposalTimeout;
    }

    // ---------- failure detection ----------

    private void heard(long now, NodeInfo from, boolean isLeaving) {
        Peer p = peers.computeIfAbsent(from.id(), id -> new Peer());
        if (p.info != null && p.info.incarnation() > from.incarnation()) return;      // a late message from before its restart
        p.info = from;
        p.heardAt = now;
        p.leaving = isLeaving;
    }

    private boolean alive(long now, String id) {
        if (id.equals(self.id())) return true;
        Peer p = peers.get(id);
        // A node that we never heard gets the full time, counted from when we could have heard it.
        long since = Math.max(p == null ? Long.MIN_VALUE : p.heardAt, Math.max(startedAt, p == null ? mapAt : startedAt));
        return now - since <= settings.suspectAfter;
    }

    private void pingAll(long now, List<Outgoing> out) {
        lastPing = now;
        // Voters watch everybody. The others only talk to the voters, so the number of messages grows with the nodes, not with their square.
        Map<String, Address> to = new LinkedHashMap<>();
        for (Address v : voters) to.put(v.id(), v);
        if (voter) for (NodeInfo n : map.nodes()) to.put(n.id(), Address.of(n));
        to.remove(self.id());
        Ping ping = new Ping(self, now, leaving, map);
        for (Address a : to.values()) out.add(new Outgoing(a, ping));
    }

    // ---------- agreement ----------

    /** The members as this node sees them now, by name. */
    private Collection<NodeInfo> wanted(long now) {
        TreeMap<String, NodeInfo> want = new TreeMap<>();
        for (NodeInfo n : map.nodes()) if (alive(now, n.id())) want.put(n.id(), n);
        peers.forEach((id, p) -> {
            if (p.leaving) want.remove(id);
            else if (alive(now, id)) want.put(id, p.info);           // new here, or back with a new incarnation
        });
        if (leaving) want.remove(self.id());
        else want.put(self.id(), self);
        return want.values();
    }

    private void considerProposal(long now, List<Outgoing> out) {
        List<NodeInfo> want = List.copyOf(wanted(now));
        if (want.equals(map.nodes()) || want.isEmpty()) {
            differentSince = -1;
            return;
        }
        if (differentSince < 0) differentSince = now;
        if (proposal != null || now < nextTry) return;
        // After a restart our old votes are forgotten. Any proposal that could still be waiting for them is over after this time.
        if (now - startedAt < settings.proposalTimeout * 2) return;
        // Take turns: the voter with the lowest name goes at once, the next one only if that did not help. Otherwise all would propose at
        // the same moment and split the votes.
        long rank = voters.stream().filter(v -> v.id().compareTo(self.id()) < 0 && alive(now, v.id())).count();
        if (now - differentSince < rank * settings.stagger) return;

        // Starting from the time of day keeps epochs growing even when the whole cluster restarts and nobody remembers the last one.
        long epoch = Math.max(Math.max(map.epoch(), votedEpoch) + 1, map.epoch() == 0 ? wallSeconds.getAsLong() : 0);
        ClusterMap next = new ClusterMap(epoch, want);
        vote(now, next);
        proposal = new Proposal(next, now, new java.util.HashSet<>(List.of(self.id())), new java.util.HashSet<>());
        for (Address v : voters)
            if (!v.id().equals(self.id())) out.add(new Outgoing(v, new Propose(self, map.epoch(), proposal.map)));
        decide(now, out);
    }

    private boolean agree(long now, Propose p) {
        if (now - startedAt < settings.proposalTimeout * 2) return false;
        if (p.baseEpoch != map.epoch() || p.map.epoch() <= Math.max(votedEpoch, map.epoch())) return false;
        // Never agree to a map without a node that we have just heard, whether our own map knows it or not: a map that we have not seen
        // yet may have let it in, and it may be answering already.
        if (!leaving && !p.map.contains(self)) return false;
        for (Peer peer : peers.values())
            if (!peer.leaving && now - peer.heardAt <= settings.suspectAfter && !p.map.contains(peer.info)) return false;
        // The same for a node that we could not hear yet because we have just started.
        for (NodeInfo n : map.nodes())
            if (!peers.containsKey(n.id()) && !n.id().equals(self.id()) && alive(now, n.id()) && !p.map.contains(n)) return false;
        return true;
    }

    private void decide(long now, List<Outgoing> out) {
        if (proposal == null || proposal.votes.size() < majority()) return;
        ClusterMap won = proposal.map;
        proposal = null;
        adopt(now, won);
        pingAll(now, out);              // tell everybody now, not at the next ping
    }

    private void adopt(long now, ClusterMap other) {
        if (other.epoch() <= map.epoch()) return;
        map = other;
        mapAt = now;
        differentSince = -1;
        if (proposal != null) proposal = null;      // it started from a map that is history now
    }

    private int majority() {
        return voters.size() / 2 + 1;
    }

    // ---------- output ----------

    public ClusterMap map() {
        return map;
    }

    /**
     * Until when may this node answer for its keys? Only as a member, and only for a while after a majority of the voters has confirmed
     * it. The request path compares this one number with the clock, also after a pause of the whole process.
     */
    public long servingUntil() {
        if (leaving || !map.contains(self)) return Long.MIN_VALUE;      // who leaves sends its readers to the copy at once
        long[] confirmed = voters.stream().mapToLong(v -> v.id().equals(self.id()) ? Long.MAX_VALUE / 2
                : ackedAt.getOrDefault(v.id(), NOT_CONFIRMED)).sorted().toArray();
        return confirmed[confirmed.length - majority()] + settings.fenceAfter;      // the oldest answer of the newest majority
    }

    public boolean serving(long now) {
        return now <= servingUntil();
    }

    public NodeInfo self() {
        return self;
    }
}
