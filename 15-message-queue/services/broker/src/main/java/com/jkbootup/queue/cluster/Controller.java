package com.jkbootup.queue.cluster;

import com.jkbootup.queue.cluster.ClusterView.Node;
import com.jkbootup.queue.cluster.ClusterView.PartitionState;
import com.jkbootup.queue.log.LogConfig;
import com.jkbootup.queue.net.Api;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.In;
import com.jkbootup.queue.net.Out;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.net.Reply;
import com.jkbootup.queue.net.Secrets;
import com.jkbootup.queue.net.Server;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The controller process: {@link ControllerState} behind a lock, a journal and the network. There is one. While it is down nothing is lost and
 * messages keep flowing, but no new leader can be chosen; a restart reads the journal and goes on.
 */
public final class Controller implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(Controller.class);

    /** @param heartbeatMs how long a heartbeat waits for news before it is answered; the session is several of these */
    public record Settings(int port, Path dir, long sessionMs, long heartbeatMs, long preferFirstAfterMs, int offsetsPartitions, int offsetsReplication) {}

    /** Its number in the handshake; brokers count from 1. */
    public static final int CONTROLLER = 0;
    private final Settings settings;
    private final Clock clock;
    private final MetadataJournal journal;
    private final ControllerState state;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final Server server;
    private volatile ClusterView view;
    private volatile boolean closed;

    public Controller(Settings settings, Secrets secrets, Clock clock) throws IOException {
        this.settings = settings;
        this.clock = clock;
        this.journal = new MetadataJournal(settings.dir().resolve("metadata"), clock);
        this.state = new ControllerState(settings.sessionMs(), journal::append);
        journal.replay((c, place) -> state.replay(c, place, clock.millis()));
        this.view = state.view();
        this.server = new Server(CONTROLLER, settings.port(), secrets, 1 << 20, 16 << 20, true, this::handle);
        Thread.ofPlatform().name("controller-tick").start(this::tick);
        log.info("controller on port {} with {} topics and {} known brokers", server.port(), view.topics().size(), view.nodes().size());
    }

    public int port() { return server.port(); }

    public ClusterView view() { return view; }

    private void tick() {
        while (!closed) {
            try {
                change(() -> {
                    state.tick(clock.millis());
                    if (settings.preferFirstAfterMs() > 0) state.preferFirstReplicas(clock.millis(), settings.preferFirstAfterMs());
                    return null;
                });
                Thread.sleep(Math.max(20, settings.sessionMs() / 10));
            } catch (QueueException | InterruptedException e) {
                return;                                     // shutting down
            }
        }
    }

    private <T> T change(java.util.function.Supplier<T> what) {
        lock.lock();
        try {
            if (closed) throw new QueueException(ErrorCode.CONTROLLER_UNAVAILABLE, "shutting down");
            long before = state.version();
            try {
                return what.get();
            } finally {
                if (state.version() != before) {
                    ClusterView old = view;
                    view = state.view();
                    report(old, view);
                    changed.signalAll();
                }
            }
        } finally {
            lock.unlock();
        }
    }

    private static void report(ClusterView old, ClusterView now) {
        for (Node n : now.nodes()) if (!old.node(n.id()).map(Node::alive).equals(java.util.Optional.of(n.alive()))) log.info("broker {} is {}", n.id(), n.alive() ? "alive" : "gone");
        now.topics().forEach((name, t) -> t.partitions().forEach(p -> old.partition(name, p.index()).ifPresent(o -> {
            if (o.leader() != p.leader()) log.info("{}-{}: leader {} -> {}, epoch {}, in sync {}", name, p.index(), o.leader(), p.leader(), p.leaderEpoch(), p.inSync());
            else if (!o.inSync().equals(p.inSync())) log.info("{}-{}: in sync {} -> {}", name, p.index(), o.inSync(), p.inSync());
        })));
    }

    private CompletableFuture<Reply> handle(Api api, In in, Secrets.Role role) {
        return CompletableFuture.completedFuture(switch (api) {
            case BROKER_HEARTBEAT -> heartbeat(in);
            case ALTER_ISR -> alterInSync(in);
            case CONTROLLER_CREATE_TOPIC -> createTopic(ClusterView.readSettings(in));
            default -> Reply.error(ErrorCode.INVALID_REQUEST, "the controller does not answer " + api);
        });
    }

    /**
     * The heartbeat is also how news travels: it is answered as soon as the view changes, or empty after a short wait. A new leader therefore
     * reaches the brokers within one network round trip, without a connection from the controller to each broker.
     */
    private Reply heartbeat(In in) {
        var node = new Node(in.i32(), in.i64(), in.str(), in.i32(), in.str(), in.i32(), in.str(), true);
        long known = in.i64();
        if (in.bool()) {
            change(() -> { state.leave(node.id(), node.incarnation()); return null; });
            return Reply.of(new Out().bool(false));
        }
        change(() -> { state.heartbeat(node, clock.millis()); return null; });
        lock.lock();
        try {
            long left = TimeUnit.MILLISECONDS.toNanos(settings.heartbeatMs());
            while (state.version() == known && left > 0 && !closed) left = changed.awaitNanos(left);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            lock.unlock();
        }
        ClusterView now = view;
        var out = new Out(1024).bool(now.version() != known);
        if (now.version() != known) now.write(out);
        return Reply.of(out);
    }

    private Reply alterInSync(In in) {
        String topic = in.str();
        int index = in.i32(), leader = in.i32(), epoch = in.i32(), version = in.i32();
        List<Integer> wanted = in.list(In::i32);
        var incarnations = new HashMap<Integer, Long>();
        for (int id : wanted) incarnations.put(id, in.i64());
        PartitionState now = change(() -> state.alterInSync(topic, index, leader, epoch, version, wanted, incarnations));
        var out = new Out();
        ClusterView.writePartition(out, now);
        return Reply.of(out);
    }

    private Reply createTopic(TopicRequest wish) {
        if (wish.name() != null && wish.name().startsWith("__")) throw new QueueException(ErrorCode.INVALID_REQUEST, "names that start with two underscores are internal");
        change(() -> {
            if (!state.hasTopic(ClusterView.OFFSETS_TOPIC)) state.createTopic(new TopicRequest(ClusterView.OFFSETS_TOPIC, settings.offsetsPartitions(),
                    settings.offsetsReplication(), Math.min(2, settings.offsetsReplication()), LogConfig.DEFAULT.withSegmentBytes(4 << 20).compacted()));
            state.createTopic(wish);
            return null;
        });
        return Reply.of(new Out());
    }

    @Override
    public void close() {
        closed = true;
        server.close();
        lock.lock();
        try {
            changed.signalAll();
            journal.close();
        } finally {
            lock.unlock();
        }
    }
}
