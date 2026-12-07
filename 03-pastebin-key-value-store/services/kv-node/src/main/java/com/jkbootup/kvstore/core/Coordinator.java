package com.jkbootup.kvstore.core;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Any node can coordinate any request (no leader). A write goes to the N replicas on the ring and succeeds with W acks; a read asks
 * the N replicas and succeeds with R answers, then merges their versions and repairs stale replicas.
 *
 * <p>With R + W &gt; N a read quorum overlaps every write quorum, so a read sees the latest acknowledged write. With a <em>sloppy</em>
 * quorum a write acknowledged by stand-in nodes (hinted handoff) counts toward W: writes stay available when replicas are down,
 * but that overlap guarantee no longer holds until the hints are delivered. That is the availability/consistency trade-off, chosen
 * per cluster by {@link Config#sloppyQuorum()}.
 */
public final class Coordinator implements AutoCloseable {
    public record Config(int n, int r, int w, int standIns, boolean sloppyQuorum, Duration timeout) {
        public Config {
            if (n < 1 || r < 1 || w < 1 || r > n || w > n) throw new IllegalArgumentException("need 1 <= r, w <= n");
        }
    }

    public record PutResult(VectorClock clock, int replicaAcks, int hintedAcks) {}

    /** {@code versions}: the live siblings (empty when absent or deleted). {@code context}: pass it back on the next write. */
    public record GetResult(List<Versioned> versions, VectorClock context, int responded, int repaired) {}

    private final String selfId;
    private final HashRing ring;
    private final Map<String, Peer> peers;
    private final Config config;
    private final LongSupplier nowMs;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    public Coordinator(String selfId, HashRing ring, Map<String, Peer> peers, Config config, LongSupplier nowMs) {
        this.selfId = selfId;
        this.ring = ring;
        this.peers = Map.copyOf(peers);
        this.config = config;
        this.nowMs = nowMs;
    }

    /** {@code value == null} deletes (writes a tombstone). {@code ttlMs <= 0}: no expiry. */
    public PutResult put(String key, String value, VectorClock context, long ttlMs) {
        long now = nowMs.getAsLong();
        VectorClock clock = (context == null ? VectorClock.EMPTY : context).increment(selfId);
        Versioned version = new Versioned(value, clock, ttlMs > 0 ? now + ttlMs : 0, now);

        List<String> replicas = ring.preferenceList(key, config.n());
        List<String> failed = new ArrayList<>();
        int acks = 0;
        List<Future<Boolean>> futures = new ArrayList<>();
        for (String id : replicas) futures.add(pool.submit(() -> { peers.get(id).put(key, version); return true; }));
        for (int i = 0; i < futures.size(); i++) {
            if (await(futures.get(i))) acks++; else failed.add(replicas.get(i));
        }

        int hinted = 0;
        List<String> standIns = new ArrayList<>(ring.standIns(key, config.n(), config.standIns()));
        for (String target : failed) {
            for (var it = standIns.iterator(); it.hasNext(); ) {
                String standIn = it.next();
                if (hintTo(standIn, target, key, version)) {
                    hinted++;
                    it.remove();
                    break;
                }
            }
        }
        int counted = acks + (config.sloppyQuorum() ? hinted : 0);
        if (counted < config.w()) throw new QuorumNotReachedException("write", counted, config.w());
        return new PutResult(clock, acks, hinted);
    }

    public GetResult get(String key) {
        List<String> replicas = ring.preferenceList(key, config.n());
        Map<String, List<Versioned>> answers = new HashMap<>();
        List<Future<List<Versioned>>> futures = new ArrayList<>();
        for (String id : replicas) futures.add(pool.submit(() -> peers.get(id).get(key)));
        for (int i = 0; i < futures.size(); i++) {
            try {
                answers.put(replicas.get(i), futures.get(i).get(config.timeout().toMillis(), TimeUnit.MILLISECONDS));
            } catch (Exception e) {
                futures.get(i).cancel(true);
            }
        }
        if (answers.size() < config.r()) throw new QuorumNotReachedException("read", answers.size(), config.r());

        List<Versioned> all = new ArrayList<>();
        answers.values().forEach(all::addAll);
        List<Versioned> merged = Versioned.reconcile(all);

        int repaired = 0;
        for (var e : answers.entrySet()) {                                  // read repair: bring stale replicas up to date
            for (Versioned v : merged) {
                boolean has = e.getValue().stream().anyMatch(x -> x.clock().compare(v.clock()) == VectorClock.Order.EQUAL);
                if (!has) {
                    try {
                        peers.get(e.getKey()).put(key, v);
                        repaired++;
                    } catch (PeerUnavailableException ignored) {
                        // it went down since it answered; the next read repairs it
                    }
                }
            }
        }

        VectorClock context = VectorClock.EMPTY;
        for (Versioned v : merged) context = context.merge(v.clock());
        List<Versioned> live = merged.stream().filter(v -> !v.tombstone()).toList();
        return new GetResult(live, context, answers.size(), repaired);
    }

    private boolean hintTo(String standIn, String target, String key, Versioned version) {
        try {
            peers.get(standIn).hint(target, key, version);
            return true;
        } catch (PeerUnavailableException e) {
            return false;
        }
    }

    private boolean await(Future<Boolean> f) {
        try {
            return f.get(config.timeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            f.cancel(true);
            return false;
        }
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }
}
