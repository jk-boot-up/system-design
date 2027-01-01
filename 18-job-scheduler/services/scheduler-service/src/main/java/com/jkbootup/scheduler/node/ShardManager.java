package com.jkbootup.scheduler.node;

import com.jkbootup.scheduler.core.FairShare;
import com.jkbootup.scheduler.core.Shards;
import com.jkbootup.scheduler.store.ShardStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps this node's leases alive and its share fair. Called every few seconds by one thread.
 *
 * <p>The lease end is judged by a monotonic timer read <em>before</em> the renewal was sent. The database starts counting later than that, so this node
 * always stops believing in its lease before the database gives it to somebody else.
 */
public final class ShardManager {
    static final Duration SAFETY = Duration.ofSeconds(2);
    private static final Logger log = LoggerFactory.getLogger(ShardManager.class);

    private record Owned(Map<Integer, Long> epochs, long validUntilNanos) {}

    private final ShardStore store;
    private final String node;
    private final Duration ttl;
    private final LongSupplier nanos;
    private volatile Owned owned = new Owned(Map.of(), 0);
    private volatile int liveNodes;

    public ShardManager(ShardStore store, String node, Duration ttl, LongSupplier nanos) {
        this.store = store; this.node = node; this.ttl = ttl; this.nanos = nanos;
    }

    public void round() {
        long before = nanos.getAsLong();
        int live = store.heartbeat(node, ttl);
        Map<Integer, Long> now = new TreeMap<>(store.renew(node, ttl));
        int change = FairShare.change(now.size(), Shards.COUNT, live);
        if (change < 0) {
            List<Integer> surplus = now.keySet().stream().skip(now.size() + change).toList();
            store.release(node, surplus);
            surplus.forEach(now::remove);
            log.info("gave back {} shards, {} left, {} nodes alive", surplus.size(), now.size(), live);
        } else if (change > 0) {
            Map<Integer, Long> won = store.acquire(node, ttl, change);
            now.putAll(won);
            if (!won.isEmpty()) log.info("took {} shards, now {}, {} nodes alive", won.size(), now.size(), live);
        }
        liveNodes = live;
        owned = new Owned(Map.copyOf(now), before + ttl.minus(SAFETY).toNanos());
    }

    /** Shard to epoch, or nothing at all when the lease can no longer be trusted. */
    public Map<Integer, Long> owned() {
        Owned o = owned;
        return nanos.getAsLong() - o.validUntilNanos() < 0 ? o.epochs() : Map.of();
    }

    public int liveNodes() { return liveNodes; }

    public void leave() {
        owned = new Owned(Map.of(), 0);
        store.leave(node);
    }
}
