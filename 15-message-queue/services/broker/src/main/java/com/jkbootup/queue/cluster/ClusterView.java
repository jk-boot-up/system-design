package com.jkbootup.queue.cluster;

import com.jkbootup.queue.log.LogConfig;
import com.jkbootup.queue.net.In;
import com.jkbootup.queue.net.Out;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Everything the controller has decided, as one immutable value with a version. Brokers and clients keep a copy and act on it. A copy may be old;
 * what makes that safe is the leader epoch of every partition, not the freshness of the copy.
 */
public record ClusterView(long version, List<Node> nodes, Map<String, Topic> topics) {
    /** The internal topic that holds the positions of the consumer groups. */
    public static final String OFFSETS_TOPIC = "__offsets";
    public static final ClusterView EMPTY = new ClusterView(0, List.of(), Map.of());

    /** @param incarnation a random number for each start of the process: the same broker with another number has restarted */
    public record Node(int id, long incarnation, String host, int port, String externalHost, int externalPort, String zone, boolean alive) {}

    public record Topic(String name, int partitionCount, int replicationFactor, int minInSync, LogConfig config, List<PartitionState> partitions) {}

    /**
     * @param leader      -1 when no in-sync replica is alive
     * @param leaderEpoch grows with every change of leader: messages and requests of older leaders are recognised by it
     * @param version     grows with every change, so that two updates of the in-sync set cannot overwrite each other
     * @param replicas    in order of preference; the first one should lead when all is well
     */
    public record PartitionState(int index, int leader, int leaderEpoch, int version, List<Integer> replicas, List<Integer> inSync) {}

    public Optional<PartitionState> partition(String topic, int index) {
        Topic t = topics.get(topic);
        return t == null || index < 0 || index >= t.partitions.size() ? Optional.empty() : Optional.of(t.partitions.get(index));
    }

    public Optional<Node> node(int id) {
        return nodes.stream().filter(n -> n.id == id).findFirst();
    }

    /** The partition of the offsets topic that owns a group; the leader of this partition is the coordinator of the group. */
    public static int coordinatorPartition(String group, int partitions) {
        return Math.floorMod(group.hashCode() * 0x9E3779B9, partitions);
    }

    // ---------- on the wire ----------

    public void write(Out out) {
        out.i64(version).list(nodes, (o, n) -> o.i32(n.id).i64(n.incarnation).str(n.host).i32(n.port).str(n.externalHost).i32(n.externalPort).str(n.zone).bool(n.alive));
        out.list(List.copyOf(topics.values()), ClusterView::writeTopic);
    }

    public static ClusterView read(In in) {
        return new ClusterView(in.i64(),
                in.list(i -> new Node(i.i32(), i.i64(), i.str(), i.i32(), i.str(), i.i32(), i.str(), i.bool())),
                in.list(ClusterView::readTopic).stream().collect(Collectors.toMap(Topic::name, t -> t, (a, b) -> b, TreeMap::new)));
    }

    static void writeTopic(Out out, Topic t) {
        writeSettings(out, t.name, t.partitionCount, t.replicationFactor, t.minInSync, t.config);
        out.list(t.partitions, ClusterView::writePartition);
    }

    static Topic readTopic(In in) {
        TopicRequest r = readSettings(in);
        return new Topic(r.name(), r.partitions(), r.replicationFactor(), r.minInSync(), r.config(), in.list(ClusterView::readPartition));
    }

    public static void writeSettings(Out out, String name, int partitions, int rf, int minInSync, LogConfig c) {
        out.str(name).i32(partitions).i32(rf).i32(minInSync).i32(c.segmentBytes()).i64(c.segmentMs()).i64(c.retentionMs()).i64(c.retentionBytes()).i32(c.indexInterval()).bool(c.compact());
    }

    public static TopicRequest readSettings(In in) {
        return new TopicRequest(in.str(), in.i32(), in.i32(), in.i32(), new LogConfig(in.i32(), in.i64(), in.i64(), in.i64(), in.i32(), in.bool()));
    }

    public static void writePartition(Out out, PartitionState p) {
        out.i32(p.index).i32(p.leader).i32(p.leaderEpoch).i32(p.version).list(p.replicas, Out::i32).list(p.inSync, Out::i32);
    }

    public static PartitionState readPartition(In in) {
        return new PartitionState(in.i32(), in.i32(), in.i32(), in.i32(), in.list(In::i32), in.list(In::i32));
    }
}
