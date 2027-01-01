package com.jkbootup.queue.client;

import com.jkbootup.queue.cluster.ClusterView;
import com.jkbootup.queue.cluster.ClusterView.Node;
import com.jkbootup.queue.cluster.TopicRequest;
import com.jkbootup.queue.net.Api;
import com.jkbootup.queue.net.Connection;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.In;
import com.jkbootup.queue.net.Out;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.net.Secrets;
import com.jkbootup.queue.net.Server;
import com.jkbootup.queue.record.TopicPartition;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.ReentrantLock;

/**
 * What producers, consumers and tools share: the addresses, the view of the cluster and the connections. Clients talk to the leader of a partition
 * directly; there is no proxy in between, so a client must be able to find the leader again after it has moved.
 */
public final class ClusterClient implements AutoCloseable {
    public static final int CALL_TIMEOUT_MS = 10_000, CONNECT_TIMEOUT_MS = 2_000;

    private record Address(String host, int port) {}

    private record Lane(int broker, String purpose) {}

    private final List<Address> bootstrap = new ArrayList<>();
    private final String secret;
    // A client inside the network of the brokers cannot use the addresses that are meant for the outside, and the other way round.
    private final boolean inside = "true".equals(System.getenv("QUEUE_INSIDE"));
    private final Map<Lane, Connection> connections = new ConcurrentHashMap<>();
    private final ReentrantLock refreshing = new ReentrantLock();
    private volatile ClusterView view = ClusterView.EMPTY;
    private volatile long refreshedAt;
    private volatile boolean closed;

    /** @param brokers host:port, comma separated; any one that answers is enough */
    public ClusterClient(String brokers, String secret) {
        for (String b : brokers.split(",")) {
            int colon = b.lastIndexOf(':');
            bootstrap.add(new Address(b.substring(0, colon).trim(), Integer.parseInt(b.substring(colon + 1).trim())));
        }
        this.secret = secret;
    }

    private Address addressOf(Node n) { return inside ? new Address(n.host(), n.port()) : new Address(n.externalHost(), n.externalPort()); }

    public ClusterView view() { return view; }

    /** Asks for the newest view; callers that arrive together share one question. */
    public ClusterView refresh() throws IOException {
        long asked = System.nanoTime();
        refreshing.lock();
        try {
            if (refreshedAt - asked > 0 && view.version() > 0) return view;
            var addresses = new ArrayList<Address>();
            for (Node n : view.nodes()) if (n.alive()) addresses.add(addressOf(n));
            java.util.Collections.shuffle(addresses);
            addresses.addAll(bootstrap);
            IOException last = null;
            for (Address a : addresses) {
                if (closed) throw new IOException("the client is closed");
                try (Connection c = Connection.open(a.host, a.port, Server.ANY, Secrets.Role.CLIENT, secret, CONNECT_TIMEOUT_MS)) {
                    ClusterView found = ClusterView.read(c.call(Api.METADATA, new Out(), CONNECT_TIMEOUT_MS));
                    if (found.version() == 0) continue;     // a broker that has not reached the controller yet
                    if (found.version() >= view.version()) view = found;
                    refreshedAt = System.nanoTime();
                    return view;
                } catch (IOException e) {
                    last = e;
                }
            }
            throw last != null ? last : new IOException("no broker knows the cluster yet");
        } finally {
            refreshing.unlock();
        }
    }

    /**
     * @param purpose keeps slow requests away from fast ones: a fetch that waits for news must not hold up a heartbeat behind it
     */
    public Connection connectionTo(int broker, String purpose) throws IOException {
        var lane = new Lane(broker, purpose);
        Connection c = connections.get(lane);
        if (c != null && !c.isClosed()) return c;
        synchronized (connections) {
            c = connections.get(lane);
            if (c != null && !c.isClosed()) return c;
            if (closed) throw new IOException("the client is closed");
            Node n = view.node(broker).orElseThrow(() -> new IOException("broker " + broker + " is unknown"));
            Address a = addressOf(n);
            c = Connection.open(a.host, a.port, broker, Secrets.Role.CLIENT, secret, CONNECT_TIMEOUT_MS);
            connections.put(lane, c);
            return c;
        }
    }

    public int leaderOf(TopicPartition p) throws IOException {
        var known = view.partition(p.topic(), p.partition());
        if (known.isEmpty() || known.get().leader() < 0) known = refresh().partition(p.topic(), p.partition());
        if (known.isEmpty()) throw new QueueException(ErrorCode.UNKNOWN_PARTITION, p.toString());
        if (known.get().leader() < 0) throw new QueueException(ErrorCode.NOT_LEADER, p + " has no leader at the moment");
        return known.get().leader();
    }

    int coordinatorOf(String group) throws IOException {
        var topic = view.topics().get(ClusterView.OFFSETS_TOPIC);
        if (topic == null) topic = refresh().topics().get(ClusterView.OFFSETS_TOPIC);
        if (topic == null) throw new QueueException(ErrorCode.UNKNOWN_PARTITION, "there is no offsets topic yet: create a topic first");
        return leaderOf(new TopicPartition(ClusterView.OFFSETS_TOPIC, ClusterView.coordinatorPartition(group, topic.partitions().size())));
    }

    interface Attempt<T> { T run() throws IOException; }

    /** Repeats a call that is safe to repeat, with a new view each time, until it works, fails for good or the time is over. */
    <T> T retrying(long timeoutMs, Attempt<T> attempt) {
        long until = System.nanoTime() + timeoutMs * 1_000_000;
        for (int n = 0; ; n++) {
            RuntimeException failure;
            try {
                return attempt.run();
            } catch (IOException e) {
                failure = new QueueException(ErrorCode.REQUEST_TIMED_OUT, e.getMessage());
            } catch (QueueException e) {
                if (!e.code.retriable) throw e;
                failure = e;
            }
            if (closed || System.nanoTime() > until) throw failure;
            backoff(n);
            try {
                refresh();
            } catch (IOException e) {
                // the next attempt will tell
            }
        }
    }

    /** 20, 40, 80 … at most 500 ms, and a random half of it, so that thousands of clients do not come back at the same moment. */
    static void backoff(int attempt) {
        long most = Math.min(500, 20L << Math.min(attempt, 5));
        try {
            Thread.sleep(most / 2 + ThreadLocalRandom.current().nextLong(most / 2 + 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------- administration ----------

    public void createTopic(TopicRequest wish) {
        retrying(CALL_TIMEOUT_MS, () -> {
            var out = new Out();
            ClusterView.writeSettings(out, wish.name(), wish.partitions(), wish.replicationFactor(), wish.minInSync(), wish.config());
            int broker = (view.version() == 0 ? refresh() : view).nodes().stream().filter(Node::alive).findAny().orElseThrow(() -> new IOException("no broker is alive")).id();
            connectionTo(broker, "admin").call(Api.CREATE_TOPIC, out, CALL_TIMEOUT_MS);
            return refresh();
        });
    }

    /** @param time a timestamp, or {@link com.jkbootup.queue.broker.Broker#LATEST} or EARLIEST */
    public long offset(TopicPartition p, long time) {
        return retrying(CALL_TIMEOUT_MS, () -> connectionTo(leaderOf(p), "admin").call(Api.LIST_OFFSETS, new Out().str(p.topic()).i32(p.partition()).i64(time), CALL_TIMEOUT_MS).i64());
    }

    public Map<TopicPartition, Long> positions(String group, Collection<TopicPartition> of) {
        return retrying(CALL_TIMEOUT_MS, () -> {
            var out = new Out().str(group).list(List.copyOf(of), (o, p) -> o.str(p.topic()).i32(p.partition()));
            In in = connectionTo(coordinatorOf(group), "admin").call(Api.FETCH_OFFSETS, out, CALL_TIMEOUT_MS);
            return positions(in);
        });
    }

    private static Map<TopicPartition, Long> positions(In in) {
        var found = new HashMap<TopicPartition, Long>();
        in.list(i -> found.put(new TopicPartition(i.str(), i.i32()), i.i64()));
        return found;
    }

    /** @param member null when the reader is not a member of the group but chose its partitions itself */
    void commit(String group, String member, Map<TopicPartition, Long> positions) {
        retrying(CALL_TIMEOUT_MS, () -> {
            var out = new Out().str(group).str(member).list(List.copyOf(positions.entrySet()), (o, e) -> o.str(e.getKey().topic()).i32(e.getKey().partition()).i64(e.getValue()));
            return connectionTo(coordinatorOf(group), "group").call(Api.COMMIT_OFFSETS, out, CALL_TIMEOUT_MS);
        });
    }

    public record GroupStatus(long generation, boolean settled, Map<String, List<TopicPartition>> members, Map<TopicPartition, Long> positions) {}

    public GroupStatus describeGroup(String group) {
        return retrying(CALL_TIMEOUT_MS, () -> {
            In in = connectionTo(coordinatorOf(group), "admin").call(Api.DESCRIBE_GROUP, new Out().str(group), CALL_TIMEOUT_MS);
            long generation = in.i64();
            boolean settled = in.bool();
            var members = new TreeMap<String, List<TopicPartition>>();
            in.list(i -> members.put(i.str(), i.list(j -> new TopicPartition(j.str(), j.i32()))));
            return new GroupStatus(generation, settled, members, new TreeMap<>(positions(in)));
        });
    }

    @Override
    public void close() {
        closed = true;
        synchronized (connections) {
            connections.values().forEach(Connection::close);
        }
    }
}
