package com.jkbootup.locks.node;

import com.jkbootup.locks.core.LockServer;
import com.jkbootup.locks.disk.FileRaftStorage;
import com.jkbootup.locks.http.HttpApi;
import com.jkbootup.locks.net.PeerTransport;
import com.jkbootup.locks.raft.RaftConfig;
import com.jkbootup.locks.raft.RaftNode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.random.RandomGenerator;

/**
 * A running node: one thread owns {@link LockServer}, everything else hands work to it through a queue. The thread takes whatever has gathered, runs
 * it, and flushes once; the more requests arrive at the same moment, the more of them share one write to the disk.
 */
public final class LockNode implements AutoCloseable {
    private static final int MAX_BATCH = 1024;

    private final NodeConfig config;
    private final LinkedBlockingQueue<Runnable> work = new LinkedBlockingQueue<>();
    private final FileRaftStorage storage;
    private final LockServer server;
    private final PeerTransport transport;
    private final HttpApi http;
    private final Metrics metrics = new Metrics();
    private final EventHub events = new EventHub(4096);
    private final Thread loop;
    private volatile boolean closed;
    private volatile Map<String, Object> status = Map.of();
    private final Runnable onFailure;

    public LockNode(NodeConfig config, ServerSocket peerSocket, Runnable onFailure) throws IOException {
        this.config = config;
        this.onFailure = onFailure;
        storage = new FileRaftStorage(config.data(), nanos -> metrics.time("locks_disk_sync_seconds", nanos));
        RaftConfig raft = new RaftConfig(config.id(), List.copyOf(config.peers().keySet()), config.heartbeatMs(), config.electionMinMs(), config.electionMaxMs(),
                512, config.snapshotEvery(), config.snapshotEvery() / 10);
        transport = new PeerTransport(config.id(), config.peers(), peerSocket, config.peerSecret(), (from, m) -> work.add(() -> server().receive(now(), from, m)));
        server = new LockServer(raft, storage, transport, RandomGenerator.of("L64X128MixRandom"), now(), events::publish, () -> events.reset(server().table().lastEvent()));
        events.reset(server.table().lastEvent());
        gauges();
        publishStatus();
        loop = new Thread(this::run, "lock-node-" + config.id());
        http = new HttpApi(this, config, metrics, events);
    }

    private LockServer server() {
        return server;
    }

    public void start() {
        loop.start();
        transport.start();
        http.start();
        Log.info("node started", "term", server.raft().term(), "applied", server.raft().appliedIndex(), "http", http.port());
    }

    public int httpPort() {
        return http.port();
    }

    public int id() {
        return config.id();
    }

    /** Only differences count, so the clock must never jump: not the time of day. */
    private static long now() {
        return System.nanoTime() / 1_000_000;
    }

    /** Runs {@code action} on the thread that owns the server and completes the future it was given. */
    public <T> CompletableFuture<T> ask(BiConsumer<LockServer, CompletableFuture<T>> action) {
        CompletableFuture<T> answer = new CompletableFuture<>();
        work.add(() -> action.accept(server, answer));
        return answer;
    }

    public long time() {
        return now();
    }

    private void run() {
        long tickAt = 0;
        long statusAt = 0;
        RaftNode.Role role = null;
        try {
            while (!closed) {
                Runnable first = work.poll(10, TimeUnit.MILLISECONDS);
                long t = now();
                for (int n = 0; first != null && n < MAX_BATCH; n++, first = work.poll()) first.run();
                if (first != null) first.run();
                if (t >= tickAt) {
                    server.tick(t);
                    tickAt = t + 10;
                }
                server.flush();
                if (role != server.raft().role()) {
                    role = server.raft().role();
                    metrics.count("locks_role_changes_total{role=\"" + role.name().toLowerCase() + "\"}");
                    Log.info("role changed", "role", role, "term", server.raft().term(), "leader", server.raft().leader());
                    statusAt = 0;
                }
                if (t >= statusAt) {
                    publishStatus();
                    statusAt = t + 100;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) {
            // A node that is not sure of its own state is worse than a node that is gone: the other four carry on without it.
            Log.error("the node stops because it cannot trust its state", "cause", e);
            onFailure.run();
        }
    }

    private void publishStatus() {
        RaftNode r = server.raft();
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("node", config.id());
        s.put("role", r.role().name().toLowerCase());
        s.put("term", r.term());
        s.put("leader", r.leader());
        s.put("ready", r.leader() != RaftNode.NOBODY && (r.role() != RaftNode.Role.LEADER || server.ready()));
        s.put("commitIndex", r.commitIndex());
        s.put("appliedIndex", r.appliedIndex());
        s.put("lastIndex", r.lastIndex());
        s.put("snapshotIndex", r.snapshotIndex());
        s.put("sessions", server.table().sessions().size());
        s.put("locksHeld", server.table().heldLocks());
        s.put("waiting", server.table().waiting());
        s.put("lastToken", server.table().lastToken());
        s.put("lastEvent", server.table().lastEvent());
        s.put("expiredSessions", server.expiredSessions());
        s.put("elections", r.elections());
        s.put("snapshotsSent", r.snapshotsSent());
        s.put("followerLag", r.followerLag());
        s.put("nodes", config.publicUrls());
        status = s;
    }

    /** A copy that is at most a tenth of a second old, safe to read from any thread. */
    public Map<String, Object> status() {
        return status;
    }

    private void gauges() {
        for (String[] g : new String[][] {{"locks_term", "term"}, {"locks_commit_index", "commitIndex"}, {"locks_applied_index", "appliedIndex"},
                {"locks_snapshot_index", "snapshotIndex"}, {"locks_sessions", "sessions"}, {"locks_held", "locksHeld"}, {"locks_waiting", "waiting"},
                {"locks_sessions_expired", "expiredSessions"}, {"locks_elections", "elections"}, {"locks_snapshots_sent", "snapshotsSent"}}) {
            metrics.gauge(g[0], () -> ((Number) status.get(g[1])).doubleValue());
        }
        metrics.gauge("locks_is_leader", () -> "leader".equals(status.get("role")) ? 1 : 0);
        metrics.gauge("locks_has_leader", () -> Boolean.TRUE.equals(status.get("ready")) ? 1 : 0);
        metrics.gauge("locks_loop_queue", work::size);
        metrics.gauge("locks_peer_messages_dropped", transportDropped());
        metrics.gauge("locks_follower_lag_max", () -> ((Map<?, ?>) status.get("followerLag")).values().stream().mapToLong(v -> (Long) v).max().orElse(0));
    }

    private java.util.function.DoubleSupplier transportDropped() {
        PeerTransport t = transport;
        return t::dropped;
    }

    /** Hands leadership over, answers what is open, then stops. */
    @Override
    public void close() throws IOException {
        for (int i = 0; i < 20 && "leader".equals(status.get("role")) && config.peers().size() > 1; i++) {
            ask((s, f) -> {
                s.raft().handOver();
                f.complete(null);
            });
            sleep(100);
        }
        http.close();
        closed = true;
        sleep(50);
        try {
            loop.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        transport.close();
        storage.close();
        Log.info("node stopped");
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static ServerSocket listen(int port) throws IOException {
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(port));
        return s;
    }
}
