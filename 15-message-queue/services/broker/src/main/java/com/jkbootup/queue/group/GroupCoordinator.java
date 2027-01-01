package com.jkbootup.queue.group;

import com.jkbootup.queue.cluster.ClusterView;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.record.Batch;
import com.jkbootup.queue.record.BatchBuilder;
import com.jkbootup.queue.record.Compression;
import com.jkbootup.queue.record.Message;
import com.jkbootup.queue.record.TopicPartition;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the consumer groups whose partition of the offsets topic is led by this broker. Positions are ordinary messages in that topic, replicated
 * like all others, so a new leader reads them from its own log and takes over. Membership is only in memory: after a move the members join again.
 */
public final class GroupCoordinator {
    private static final Logger log = LoggerFactory.getLogger(GroupCoordinator.class);

    /** What the coordinator needs from the broker around it. */
    public interface Storage {
        /** Replicated append to a partition of the offsets topic; completes when the message is committed. */
        CompletableFuture<Long> append(int partition, ByteBuffer batch);

        void read(int partition, java.util.function.Consumer<Batch> each);

        Collection<TopicPartition> partitionsOf(Set<String> topics);

        int offsetsPartitions();
    }

    private static final class Shard {
        final int epoch;
        final long since;
        final Map<String, ConsumerGroup> groups = new HashMap<>();
        final Map<String, Map<TopicPartition, Long>> offsets = new HashMap<>();
        volatile boolean loaded;

        Shard(int epoch, long since) {
            this.epoch = epoch;
            this.since = since;
        }
    }

    private final Storage storage;
    private final Clock clock;
    private final long sessionMs;
    private final Map<Integer, Shard> shards = new ConcurrentHashMap<>();

    public GroupCoordinator(Storage storage, Clock clock, long sessionMs) {
        this.storage = storage;
        this.clock = clock;
        this.sessionMs = sessionMs;
    }

    /** This broker now leads the partition. Loading happens in the background; until it is done, callers are told to come back. */
    public void lead(int partition, int epoch) {
        var shard = new Shard(epoch, clock.millis());
        shards.put(partition, shard);
        Thread.ofPlatform().name("offsets-loader-" + partition).start(() -> {
            try {
                synchronized (shard) {
                    storage.read(partition, b -> b.messages().forEach(m -> apply(shard, m)));
                    shard.loaded = true;
                }
                log.info("coordinating the groups of partition {} in epoch {}, {} with saved positions", partition, epoch, shard.offsets.size());
            } catch (RuntimeException e) {
                shards.remove(partition, shard);
                log.warn("could not load the positions of partition {}: {}", partition, e.toString());
            }
        });
    }

    public void resign(int partition) { shards.remove(partition); }

    private Shard shardOf(String group) {
        if (group == null || group.isEmpty() || group.length() > 200 || group.indexOf('\0') >= 0) throw new QueueException(ErrorCode.INVALID_REQUEST, "a group needs a name of 1 to 200 characters");
        int n = storage.offsetsPartitions();
        if (n == 0) throw new QueueException(ErrorCode.UNKNOWN_PARTITION, "there is no offsets topic yet: create a topic first");
        Shard s = shards.get(ClusterView.coordinatorPartition(group, n));
        if (s == null) throw new QueueException(ErrorCode.NOT_LEADER, "this broker does not coordinate " + group);
        if (!s.loaded) throw new QueueException(ErrorCode.COORDINATOR_LOADING, "positions are being read");
        return s;
    }

    private ConsumerGroup groupIn(Shard s, String name) {
        // The leader epoch is the upper half of the generation, so generations grow across coordinators without being stored.
        return s.groups.computeIfAbsent(name, g -> new ConsumerGroup(sessionMs, s.epoch == 1 ? 0 : s.since + sessionMs, (long) s.epoch << 32));
    }

    public ConsumerGroup.Grant heartbeat(String group, String member, boolean joining, Set<String> topics, Set<TopicPartition> holding) {
        Shard s = shardOf(group);
        synchronized (s) {
            return groupIn(s, group).heartbeat(member, joining, topics, holding, storage.partitionsOf(topics(s, group, topics)), clock.millis());
        }
    }

    // All topics that anybody in the group wants, so that the view of the partitions does not depend on who asks.
    private static Set<String> topics(Shard s, String group, Set<String> mine) {
        var all = new java.util.HashSet<>(mine);
        all.addAll(s.groups.get(group) == null ? Set.of() : s.groups.get(group).topics());
        return all;
    }

    public void leave(String group, String member) {
        Shard s = shardOf(group);
        synchronized (s) {
            groupIn(s, group).leave(member);
        }
    }

    /**
     * Saves positions. The answer comes after the message is on all in-sync replicas: a position that was confirmed survives the coordinator.
     *
     * @param member null for a reader that chose its partitions itself
     */
    public CompletableFuture<Void> commit(String group, String member, Map<TopicPartition, Long> positions) {
        Shard s = shardOf(group);
        int partition = ClusterView.coordinatorPartition(group, storage.offsetsPartitions());
        ByteBuffer batch;
        synchronized (s) {
            ConsumerGroup g = groupIn(s, group);
            if (member != null) g.checkOwner(member, positions.keySet(), clock.millis());
            else if (!g.isEmpty()) throw new QueueException(ErrorCode.UNKNOWN_MEMBER, "the group has members; only they may save positions");
            if (positions.isEmpty()) return CompletableFuture.completedFuture(null);
            var b = new BatchBuilder(256);
            positions.forEach((p, offset) -> b.add(clock.millis(), key(group, p), ByteBuffer.allocate(8).putLong(offset).array()));
            batch = b.build(Compression.NONE, BatchBuilder.NO_PRODUCER, 0);
        }
        return storage.append(partition, batch).thenAccept(at -> {
            synchronized (s) {
                s.offsets.computeIfAbsent(group, g -> new HashMap<>()).putAll(positions);
            }
        });
    }

    /** Saved positions; a partition without one is left out. */
    public Map<TopicPartition, Long> positions(String group, Collection<TopicPartition> of) {
        Shard s = shardOf(group);
        synchronized (s) {
            var known = s.offsets.getOrDefault(group, Map.of());
            var out = new HashMap<TopicPartition, Long>();
            for (TopicPartition p : of) if (known.containsKey(p)) out.put(p, known.get(p));
            return out;
        }
    }

    public record Status(ConsumerGroup.Description members, Map<TopicPartition, Long> positions) {}

    public Status describe(String group) {
        Shard s = shardOf(group);
        synchronized (s) {
            ConsumerGroup g = groupIn(s, group);
            g.expire(clock.millis());
            return new Status(g.describe(), Map.copyOf(s.offsets.getOrDefault(group, Map.of())));
        }
    }

    public List<String> groups() {
        var out = new ArrayList<String>();
        for (Shard s : shards.values()) synchronized (s) {
            out.addAll(s.groups.keySet());
        }
        return out.stream().sorted().toList();
    }

    // ---------- the message format of the offsets topic ----------

    private static byte[] key(String group, TopicPartition p) {
        return (group + '\0' + p.topic() + '\0' + p.partition()).getBytes(StandardCharsets.UTF_8);
    }

    private static void apply(Shard s, Message m) {
        String[] key = m.keyText().split("\0");
        s.offsets.computeIfAbsent(key[0], g -> new HashMap<>()).put(new TopicPartition(key[1], Integer.parseInt(key[2])), ByteBuffer.wrap(m.value()).getLong());
    }
}
