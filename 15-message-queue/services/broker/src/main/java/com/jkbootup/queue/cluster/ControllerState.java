package com.jkbootup.queue.cluster;

import com.jkbootup.queue.cluster.ClusterView.Node;
import com.jkbootup.queue.cluster.ClusterView.PartitionState;
import com.jkbootup.queue.cluster.ClusterView.Topic;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.QueueException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToLongFunction;

/**
 * The decisions of the controller, without network, disk or threads: who is alive, who leads, who is in sync. Every change is handed to the
 * journal before anybody can see it, and the same changes in the same order rebuild the same state.
 *
 * <p>The one safety rule: <b>only a member of the in-sync set may become leader</b>. Committed means "on every member of the in-sync set", so each
 * of them has every committed message. If none of them is alive the partition waits; it does not choose a leader that would forget messages.
 */
public final class ControllerState {

    /** A change that must be durable. */
    public sealed interface Change {
        record NodeChanged(Node node) implements Change {}
        record TopicCreated(Topic topic) implements Change {}
        record PartitionChanged(String topic, PartitionState state) implements Change {}
    }

    private final long sessionMs;
    private final ToLongFunction<Change> journal;
    private final Map<Integer, Node> nodes = new TreeMap<>();
    private final Map<String, Topic> topics = new TreeMap<>();
    private final Map<Integer, Long> lastHeard = new HashMap<>();
    private final Map<Integer, Long> aliveSince = new HashMap<>();
    private long version;

    /** @param journal makes a change durable and returns its place in the journal, which becomes the version of the view */
    public ControllerState(long sessionMs, ToLongFunction<Change> journal) {
        this.sessionMs = sessionMs;
        this.journal = journal;
    }

    /** Applies a change from the journal after a restart. Every broker gets a full session of grace: silence before now means nothing. */
    public void replay(Change c, long place, long now) {
        apply(c, place);
        if (c instanceof Change.NodeChanged(Node n)) {
            lastHeard.put(n.id(), now);
            aliveSince.put(n.id(), now);
        }
    }

    private void commit(Change c) {
        apply(c, journal.applyAsLong(c));
    }

    private void apply(Change c, long place) {
        version = place + 1;                                // compaction leaves holes, so counting the changes would go back after a restart
        switch (c) {
            case Change.NodeChanged(Node n) -> nodes.put(n.id(), n);
            case Change.TopicCreated(Topic t) -> topics.put(t.name(), t);
            case Change.PartitionChanged(String topic, PartitionState p) -> {
                Topic t = topics.get(topic);
                var list = new ArrayList<>(t.partitions());
                list.set(p.index(), p);
                topics.put(topic, new Topic(t.name(), t.partitionCount(), t.replicationFactor(), t.minInSync(), t.config(), List.copyOf(list)));
            }
        }
    }

    public long version() { return version; }

    public ClusterView view() {
        return new ClusterView(version, List.copyOf(nodes.values()), new TreeMap<>(topics));
    }

    // ---------- brokers ----------

    /** A sign of life. A new incarnation means the process restarted and may have lost what was not yet on disk. */
    public void heartbeat(Node n, long now) {
        Node known = nodes.get(n.id());
        lastHeard.put(n.id(), now);
        if (known != null && known.incarnation() != n.incarnation() && known.alive()) lost(known);       // it died and came back between two checks
        known = nodes.get(n.id());
        if (!n.equals(known)) {
            if (known == null || !known.alive() || known.incarnation() != n.incarnation()) aliveSince.put(n.id(), now);
            commit(new Change.NodeChanged(n));
            for (Topic t : List.copyOf(topics.values())) for (PartitionState p : t.partitions())
                if (p.leader() < 0) elect(t.name(), p);                                                  // it may be the one everybody waits for
        }
    }

    /** A broker that shuts down in order says so, and its partitions move at once instead of after a silent session. */
    public void leave(int id, long incarnation) {
        Node n = nodes.get(id);
        if (n != null && n.alive() && n.incarnation() == incarnation) lost(n);
    }

    /** Called regularly: declares silent brokers dead and gives their partitions new leaders. */
    public void tick(long now) {
        for (Node n : List.copyOf(nodes.values())) if (n.alive() && now - lastHeard.getOrDefault(n.id(), now) > sessionMs) lost(n);
    }

    private void lost(Node n) {
        commit(new Change.NodeChanged(new Node(n.id(), n.incarnation(), n.host(), n.port(), n.externalHost(), n.externalPort(), n.zone(), false)));
        for (Topic t : List.copyOf(topics.values())) for (PartitionState p : t.partitions()) {
            if (!p.inSync().contains(n.id())) continue;
            // The last member stays in the set even when it is dead: it is the only one that has every committed message.
            List<Integer> left = p.inSync().size() == 1 ? p.inSync() : p.inSync().stream().filter(id -> id != n.id()).toList();
            var smaller = new PartitionState(p.index(), p.leader(), p.leaderEpoch(), p.version(), p.replicas(), left);
            if (p.leader() == n.id()) elect(t.name(), smaller);
            else if (left.size() != p.inSync().size()) commit(new Change.PartitionChanged(t.name(), next(smaller, p.leader(), p.leaderEpoch(), left)));
        }
    }

    private void elect(String topic, PartitionState p) {
        int leader = p.replicas().stream().filter(id -> p.inSync().contains(id) && isAlive(id)).findFirst().orElse(-1);
        if (leader < 0 && p.leader() < 0) return;           // still nobody
        commit(new Change.PartitionChanged(topic, next(p, leader, p.leaderEpoch() + 1, p.inSync())));
    }

    private static PartitionState next(PartitionState p, int leader, int epoch, List<Integer> inSync) {
        return new PartitionState(p.index(), leader, epoch, p.version() + 1, p.replicas(), inSync);
    }

    private boolean isAlive(int id) {
        Node n = nodes.get(id);
        return n != null && n.alive();
    }

    /** After a restart a broker leads nothing. This gives partitions back to their first replica, once it is in sync and has been up for a while. */
    public int preferFirstReplicas(long now, long minimumUptimeMs) {
        int moved = 0;
        for (Topic t : List.copyOf(topics.values())) for (PartitionState p : t.partitions()) {
            int first = p.replicas().getFirst();
            if (p.leader() == first || p.leader() < 0 || !p.inSync().contains(first) || !isAlive(first)) continue;
            if (now - aliveSince.getOrDefault(first, now) < minimumUptimeMs) continue;
            commit(new Change.PartitionChanged(t.name(), next(p, first, p.leaderEpoch() + 1, p.inSync())));
            moved++;
        }
        return moved;
    }

    // ---------- in-sync set ----------

    /**
     * The leader asks to change the in-sync set. Refused when the leader is no longer the leader, when the set has changed since it looked, or
     * when it wants to add a broker that has restarted since: the copy it knows about may be gone.
     *
     * @return the state that is valid now, whether the wish was granted or not
     */
    public PartitionState alterInSync(String topic, int index, int leader, int leaderEpoch, int expectedVersion, List<Integer> wanted, Map<Integer, Long> incarnations) {
        Topic t = topics.get(topic);
        if (t == null || index < 0 || index >= t.partitions().size()) throw new QueueException(ErrorCode.UNKNOWN_PARTITION, topic + "-" + index);
        PartitionState p = t.partitions().get(index);
        boolean valid = p.leader() == leader && p.leaderEpoch() == leaderEpoch && p.version() == expectedVersion
                && wanted.contains(leader) && p.replicas().containsAll(wanted)
                && wanted.stream().filter(id -> !p.inSync().contains(id)).allMatch(id -> isAlive(id) && incarnations.getOrDefault(id, 0L) == nodes.get(id).incarnation());
        if (!valid) return p;
        PartitionState now = next(p, p.leader(), p.leaderEpoch(), p.replicas().stream().filter(wanted::contains).toList());
        commit(new Change.PartitionChanged(topic, now));
        return now;
    }

    // ---------- topics ----------

    public void createTopic(TopicRequest wish) {
        TopicRequest r = wish.checked();
        if (topics.containsKey(r.name())) throw new QueueException(ErrorCode.TOPIC_EXISTS, r.name());
        var alive = nodes.values().stream().filter(Node::alive).map(n -> new Placement.Candidate(n.id(), n.zone())).toList();
        if (alive.size() < r.replicationFactor())
            throw new QueueException(ErrorCode.NOT_ENOUGH_REPLICAS, r.replicationFactor() + " replicas need as many brokers, " + alive.size() + " are alive");
        var placed = Placement.assign(alive, r.partitions(), r.replicationFactor(), topics.size());
        var partitions = new ArrayList<PartitionState>();
        for (int i = 0; i < placed.size(); i++) partitions.add(new PartitionState(i, placed.get(i).getFirst(), 1, 1, placed.get(i), placed.get(i)));
        commit(new Change.TopicCreated(new Topic(r.name(), r.partitions(), r.replicationFactor(), r.minInSync(), r.config(), List.copyOf(partitions))));
    }

    public boolean hasTopic(String name) { return topics.containsKey(name); }
}
