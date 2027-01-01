package com.jkbootup.queue.broker;

import com.jkbootup.queue.cluster.ClusterView.Node;
import com.jkbootup.queue.log.PartitionLog;
import com.jkbootup.queue.log.StorageException;
import com.jkbootup.queue.net.Api;
import com.jkbootup.queue.net.Connection;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.In;
import com.jkbootup.queue.net.Out;
import com.jkbootup.queue.net.QueueException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Copies all partitions that one other broker leads, over one connection and in one request at a time. Followers pull: a slow follower is then
 * simply late, and the leader needs no buffer and no state about what it has sent.
 */
final class ReplicaFetcher {
    private static final Logger log = LoggerFactory.getLogger(ReplicaFetcher.class);
    private static final int MAX_WAIT_MS = 200, TIMEOUT_MS = 5_000, PER_PARTITION = 1 << 20, PER_REQUEST = 8 << 20;

    interface Connector { Connection open(Node node) throws IOException; }

    private record Asked(Replica replica, Replica.Position position) {}

    private final int me;
    private final long incarnation;
    private final int leader;
    private final Function<Integer, Node> nodes;
    private final Supplier<List<Replica>> following;
    private final Connector connector;
    private final java.util.function.Consumer<StorageException> fatal;
    private final Signal changed = new Signal();
    private volatile boolean stopped;
    private volatile Connection connection;
    private int turn;

    ReplicaFetcher(int me, long incarnation, int leader, Function<Integer, Node> nodes, Supplier<List<Replica>> following, Connector connector,
                   java.util.function.Consumer<StorageException> fatal) {
        this.me = me;
        this.incarnation = incarnation;
        this.leader = leader;
        this.nodes = nodes;
        this.following = following;
        this.connector = connector;
        this.fatal = fatal;
        Thread.ofPlatform().name("fetch-from-" + leader).start(this::run);
    }

    /** The view changed: there may be other partitions to follow. */
    void wake() { changed.raise(); }

    void stop() {
        stopped = true;
        wake();
        Connection c = connection;
        if (c != null) c.close();
    }

    private void run() {
        while (!stopped) {
            try {
                if (!fetch()) changed.await(System.nanoTime() + TimeUnit.SECONDS.toNanos(1));
            } catch (IOException | QueueException e) {
                if (stopped) return;
                log.debug("fetch from {} failed: {}", leader, e.toString());
                pause(100);
            } catch (StorageException e) {
                if (!stopped) fatal.accept(e);
                return;
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                if (stopped) return;
                log.error("fetch from {} failed", leader, e);
                pause(500);
            }
        }
    }

    private void pause(long ms) {
        try {
            changed.await(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms));
        } catch (InterruptedException e) {
            stopped = true;
        }
    }

    private boolean fetch() throws IOException {
        var asked = new ArrayList<Asked>();
        for (Replica r : following.get()) {
            Replica.Position p = r.position();
            if (p != null && r.state().leader() == leader) asked.add(new Asked(r, p));
        }
        if (asked.isEmpty()) return false;
        Collections.rotate(asked, turn++ % asked.size());   // when the answer is full, another partition comes first next time
        Connection c = connection;
        if (c == null || c.isClosed()) connection = c = connector.open(nodes.apply(leader));
        if (stopped) c.close();
        var out = new Out(64 * asked.size()).i32(me).i64(incarnation).i32(MAX_WAIT_MS).i32(1).i32(PER_REQUEST);
        out.list(asked, (o, a) -> o.str(a.replica.id.topic()).i32(a.replica.id.partition()).i32(a.position.epoch()).i64(a.position.offset()).i32(a.position.lastEpoch()).i32(PER_PARTITION));
        In in = c.call(Api.REPLICA_FETCH, out, TIMEOUT_MS);
        if (in.i32() != asked.size()) throw new IOException("broker " + leader + " answered for another number of partitions");
        boolean refused = false;
        for (Asked a : asked) {
            var error = ErrorCode.values()[in.i16()];
            long highWatermark = in.i64(), start = in.i64();
            var diverged = new PartitionLog.EpochEnd(in.i32(), in.i64());
            boolean cut = in.bool();
            ByteBuffer batches = in.bytes();
            int epoch = a.position.epoch();
            if (error == ErrorCode.OFFSET_OUT_OF_RANGE) a.replica.restartAt(epoch, start);
            else if (error != ErrorCode.NONE) refused = true;       // the two brokers do not have the same view yet
            else if (cut) a.replica.diverged(epoch, diverged);
            else a.replica.append(epoch, a.position.offset(), batches, highWatermark, start);
        }
        if (refused) pause(50);
        return true;
    }
}
