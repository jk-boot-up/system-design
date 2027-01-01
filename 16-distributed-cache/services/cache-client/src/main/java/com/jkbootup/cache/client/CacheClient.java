package com.jkbootup.cache.client;

import static com.jkbootup.cache.client.NodeConnection.utf8;

import com.jkbootup.cache.cluster.ClusterMap;
import com.jkbootup.cache.cluster.NodeInfo;
import com.jkbootup.cache.resp.RespError;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.LongAdder;

/**
 * Talks to the cluster. It holds the cluster map and computes the owner of a key itself, so a request makes one network trip and there
 * is no proxy to size, pay for and lose. The price is that the client can be behind: a node that does not own a key says so (MOVED),
 * and the client fetches the newer map and asks again.
 *
 * <p>The application should set the security properties {@code networkaddress.cache.ttl} to 1 and {@code networkaddress.cache.negative.ttl}
 * to 0 at its start. Java otherwise remembers for ten seconds that the name of a dead node was not found, also when it is back.
 */
public final class CacheClient implements AutoCloseable {
    public record Settings(List<String> seeds, String password, Duration timeout, int connectionsPerNode, boolean readReplicaOnFailure) {
        public static Settings of(List<String> seeds, String password) {
            return new Settings(seeds, password, Duration.ofMillis(150), 2, true);
        }
    }

    public record Value(byte[] bytes, long remainingMillis, boolean hot) {
    }

    /** What a node says about a key that is not there: "you fetch it" (a token) or "somebody already does" (no token). */
    public record Lookup(Value value, long leaseToken, boolean fromReplica) {
        public boolean hit() {
            return value != null;
        }

        public boolean mayLoad() {
            return leaseToken > 0;
        }
    }

    private static final int BREAKER_FAILURES = 5;
    private static final long BREAKER_OPEN_MILLIS = 300;
    private static final long POLL_MILLIS = 500;

    private final Settings settings;
    private final Map<String, AtomicReferenceArray<NodeConnection>> connections = new ConcurrentHashMap<>();
    private final Map<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();
    private final Thread poller;
    private volatile ClusterMap map = ClusterMap.NONE;
    private volatile boolean closed;

    public final LongAdder moved = new LongAdder(), failures = new LongAdder(), replicaReads = new LongAdder();

    public CacheClient(Settings settings) {
        this.settings = settings;
        refresh(0);
        poller = Thread.ofVirtual().name("cache-map-poller").start(this::poll);
    }

    // ---------- operations ----------

    public Value get(String key) {
        return switch (call(key, true, utf8("GET"), utf8(key))) {
            case null -> null;
            case byte[] b -> new Value(b, -1, false);
            case Object other -> throw unexpected(other);
        };
    }

    /** Reads, and on a miss asks for the right to load. The node gives that right to one caller at a time. */
    public Lookup getOrLease(String key) {
        Object reply = call(key, true, utf8("GETL"), utf8(key));
        if (reply == null) return new Lookup(null, 0, true);                                        // the copy had nothing either
        if (reply instanceof byte[] copy) return new Lookup(new Value(copy, -1, false), 0, true);     // answered by the copy
        Object[] r = (Object[]) reply;
        return switch (new String((byte[]) r[0])) {
            case "HIT" -> new Lookup(new Value((byte[]) r[1], (Long) r[2], (Long) r[3] == 1), 0, false);
            case "LEASE" -> new Lookup(null, (Long) r[1], false);
            case "WAIT" -> new Lookup(null, 0, false);
            default -> throw unexpected(r[0]);
        };
    }

    /** The right to reload a value that is still there, for an early refresh; 0 when somebody else has it. */
    public long lease(String key) {
        return (Long) call(key, false, utf8("LEASE"), utf8(key));
    }

    /** Stores what was loaded under a lease. False: the key was deleted meanwhile, so the loaded value may be old and was not stored. */
    public boolean setWithLease(String key, long token, byte[] value, Duration ttl) {
        return (Long) call(key, false, utf8("SETL"), utf8(key), utf8(Long.toString(token)), value, utf8(Long.toString(ttl.toMillis()))) == 1;
    }

    public void set(String key, byte[] value, Duration ttl) {
        call(key, false, utf8("SET"), utf8(key), value, utf8("PX"), utf8(Long.toString(ttl.toMillis())));
    }

    /**
     * Deletes on the owner and on the copy. An exception means that one of the two may still have the old value; the caller must try
     * again later, because a lost delete is a wrong answer, while a lost set is only one more miss.
     */
    public boolean delete(String key) {
        return (Long) call(key, false, utf8("DEL"), utf8(key)) == 1;
    }

    // ---------- routing ----------

    private Object call(String key, boolean read, byte[]... command) {
        CacheUnavailableException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            ClusterMap current = map;
            NodeInfo owner = current.primary(key);
            if (owner == null) {
                refresh(current.epoch());
                last = new CacheUnavailableException("no cluster map yet", null);
                continue;
            }
            Object reply;
            try {
                reply = ask(owner, command);
                // It answers, but it is cut off from the others or about to leave. For a reader that is the same as silence.
                if (reply instanceof RespError e && e.code().equals("CLUSTERDOWN")) throw new CacheUnavailableException(e.message(), null);
            } catch (CacheUnavailableException e) {
                failures.increment();
                NodeInfo copy = current.replica(key);
                if (!read || !settings.readReplicaOnFailure() || copy == null) throw e;
                // The cluster has not replaced the owner yet. The copy may be a few milliseconds old, but it is there.
                Object fromCopy = ask(copy, utf8("GETR"), utf8(key));
                if (fromCopy instanceof RespError error) throw new CacheUnavailableException(error.message(), null);
                replicaReads.increment();
                return fromCopy;
            }
            if (!(reply instanceof RespError error)) return reply;
            switch (error.code()) {
                case "MOVED" -> {
                    moved.increment();
                    refresh(current.epoch());
                    last = new CacheUnavailableException(error.message(), null);
                    // the node knows a newer map than the one we could get: give the others one ping interval to hear about it
                    if (map.epoch() == current.epoch()) pause(50);
                }
                case "NOREPL" -> throw new CacheUnavailableException(error.message(), null);
                default -> throw new IllegalArgumentException(error.message());
            }
        }
        throw last;
    }

    private Object ask(NodeInfo node, byte[]... command) {
        CircuitBreaker breaker = breakers.computeIfAbsent(node.id(), id -> new CircuitBreaker(BREAKER_FAILURES, BREAKER_OPEN_MILLIS,
                () -> System.nanoTime() / 1_000_000));
        if (!breaker.allow()) throw new CacheUnavailableException(node.id() + " is not answering", null);
        try {
            Object reply = connection(node.address()).send(command).get(settings.timeout().toMillis(), TimeUnit.MILLISECONDS);
            breaker.succeeded();
            return reply;
        } catch (IOException | ExecutionException | TimeoutException e) {
            breaker.failed();
            throw new CacheUnavailableException(node.id() + ": " + e, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CacheUnavailableException("interrupted", e);
        }
    }

    private NodeConnection connection(String address) throws IOException {
        var slots = connections.computeIfAbsent(address, a -> new AtomicReferenceArray<>(settings.connectionsPerNode()));
        int slot = ThreadLocalRandom.current().nextInt(slots.length());
        NodeConnection c = slots.get(slot);
        if (c != null && !c.isClosed()) return c;
        int colon = address.lastIndexOf(':');
        NodeConnection fresh = new NodeConnection(address.substring(0, colon), Integer.parseInt(address.substring(colon + 1)),
                settings.password(), settings.timeout());
        if (slots.compareAndSet(slot, c, fresh)) return fresh;
        fresh.close();                              // another caller was quicker
        NodeConnection winner = slots.get(slot);
        if (winner == null) throw new IOException("connection closed");
        return winner;
    }

    // ---------- the cluster map ----------

    public ClusterMap map() {
        return map;
    }

    private void poll() {
        while (!closed) {
            pause(POLL_MILLIS);
            if (!closed) refresh(map.epoch());
        }
    }

    /** Fetches the map from any node that answers. Callers that arrive while one is fetching share its result. */
    private synchronized void refresh(long knownEpoch) {
        if (map.epoch() > knownEpoch) return;
        List<String> addresses = new ArrayList<>(map.nodes().stream().map(NodeInfo::address).toList());
        for (String seed : settings.seeds()) if (!addresses.contains(seed)) addresses.add(seed);
        Collections.shuffle(addresses);
        for (String address : addresses) {
            try {
                Object reply = connection(address).send(utf8("CLUSTER"), utf8("MAP")).get(settings.timeout().toMillis(), TimeUnit.MILLISECONDS);
                if (reply instanceof byte[] b) {
                    ClusterMap seen = ClusterMap.decode(new String(b));
                    if (seen.epoch() > map.epoch()) adopt(seen);
                    if (seen.epoch() > 0) return;
                }
            } catch (IOException | ExecutionException | TimeoutException | IllegalArgumentException e) {
                // the next node may know
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void adopt(ClusterMap next) {
        map = next;
        List<String> addresses = next.nodes().stream().map(NodeInfo::address).toList();
        connections.forEach((address, slots) -> {
            if (addresses.contains(address) || settings.seeds().contains(address)) return;
            connections.remove(address);
            for (int i = 0; i < slots.length(); i++) if (slots.get(i) != null) slots.get(i).close();
        });
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static IllegalStateException unexpected(Object reply) {
        return new IllegalStateException("unexpected reply: " + reply);
    }

    @Override
    public void close() {
        closed = true;
        poller.interrupt();
        connections.values().forEach(slots -> {
            for (int i = 0; i < slots.length(); i++) if (slots.get(i) != null) slots.get(i).close();
        });
    }
}
