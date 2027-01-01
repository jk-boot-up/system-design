package com.jkbootup.queue.cluster;

import com.jkbootup.queue.cluster.ControllerState.Change;
import com.jkbootup.queue.log.LogConfig;
import com.jkbootup.queue.log.PartitionLog;
import com.jkbootup.queue.net.In;
import com.jkbootup.queue.net.Out;
import com.jkbootup.queue.record.Batch;
import com.jkbootup.queue.record.BatchBuilder;
import com.jkbootup.queue.record.Compression;
import com.jkbootup.queue.record.Message;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.function.ObjLongConsumer;

/**
 * Keeps the decisions of the controller in the same kind of log that holds the messages: compacted, so that only the newest state of every broker,
 * topic and partition stays, and forced to disk with every change.
 */
final class MetadataJournal implements AutoCloseable {
    private static final LogConfig CONFIG = LogConfig.DEFAULT.withSegmentBytes(1 << 20).compacted();

    private final PartitionLog log;
    private final Clock clock;

    MetadataJournal(Path dir, Clock clock) {
        this.log = PartitionLog.open(dir, CONFIG, clock);
        this.clock = clock;
    }

    /** @return the offset of the change, which only grows, also across restarts and compaction */
    long append(Change c) {
        String key;
        var value = new Out();
        switch (c) {
            case Change.NodeChanged(ClusterView.Node n) -> {
                key = "node/" + n.id();
                value.i8(0).i32(n.id()).i64(n.incarnation()).str(n.host()).i32(n.port()).str(n.externalHost()).i32(n.externalPort()).str(n.zone()).bool(n.alive());
            }
            case Change.TopicCreated(ClusterView.Topic t) -> {
                key = "topic/" + t.name();
                ClusterView.writeTopic(value.i8(1), t);
            }
            case Change.PartitionChanged(String topic, ClusterView.PartitionState p) -> {
                key = "partition/" + topic + "/" + p.index();
                ClusterView.writePartition(value.i8(2).str(topic), p);
            }
        }
        ByteBuffer body = value.done();
        byte[] bytes = new byte[body.remaining()];
        body.get(bytes);
        ByteBuffer batch = new BatchBuilder(bytes.length + 64).add(clock.millis(), key.getBytes(StandardCharsets.UTF_8), bytes).build(Compression.NONE, BatchBuilder.NO_PRODUCER, 0);
        long last = log.appendAsLeader(batch, 0).lastOffset();
        log.flushTo(last + 1);
        if (log.segmentCount() > 4) log.compact(log.end());
        return last;
    }

    /** The topic record is older than the records of its partitions, and compaction keeps the order, so replay always finds the topic first. */
    void replay(ObjLongConsumer<Change> each) {
        log.forEach((Batch b) -> b.messages().forEach((Message m) -> each.accept(decode(m.value()), m.offset())));
    }

    private static Change decode(byte[] value) {
        var in = new In(ByteBuffer.wrap(value));
        return switch (in.i8()) {
            case 0 -> new Change.NodeChanged(new ClusterView.Node(in.i32(), in.i64(), in.str(), in.i32(), in.str(), in.i32(), in.str(), in.bool()));
            case 1 -> new Change.TopicCreated(ClusterView.readTopic(in));
            case 2 -> new Change.PartitionChanged(in.str(), ClusterView.readPartition(in));
            default -> throw new IllegalStateException("unknown metadata record");
        };
    }

    @Override
    public void close() { log.close(); }
}
