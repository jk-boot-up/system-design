package com.jkbootup.cache.node;

import static com.jkbootup.cache.client.NodeConnection.utf8;

import com.jkbootup.cache.cluster.NodeInfo;
import com.jkbootup.cache.resp.RespError;
import com.jkbootup.cache.store.CacheStore;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

/**
 * Keeps the copy of every key on its second node.
 *
 * <p>Sets and deletes are not treated alike. A set that gets lost costs one more miss, so it is sent and not waited for. A delete that
 * gets lost leaves an old value on the copy, and a failover would bring that value back; so the caller waits until the copy confirmed.
 */
final class Replicator {
    private static final long DELETE_ACK_MILLIS = 100;

    private final PeerLinks links;
    private final Set<String> behind = ConcurrentHashMap.newKeySet();
    final LongAdder sent = new LongAdder(), failed = new LongAdder(), unconfirmedDeletes = new LongAdder();

    Replicator(PeerLinks links) {
        this.links = links;
    }

    void set(NodeInfo copy, String key, CacheStore.Value v) {
        if (copy == null) return;
        sendSet(copy, key, v).whenComplete((reply, error) -> {
            if (error != null || reply instanceof RespError) {
                failed.increment();
                behind.add(copy.id());            // it may hold an older value of this key now; the rebalancer sends everything again
            }
        });
    }

    CompletableFuture<Object> sendSet(NodeInfo to, String key, CacheStore.Value v) {
        sent.increment();
        // the remaining life, not a time of day: the clocks of two nodes never agree
        long ttl = v.remainingMillis() < 0 ? 0 : Math.max(1, v.remainingMillis());
        return links.send("data", to.host(), to.port(), utf8("REPL"), utf8("SET"), utf8(key), v.bytes(), utf8(Long.toString(ttl)),
                utf8(Long.toString(v.version())));
    }

    /** True when the copy has confirmed, or when there is no copy. */
    boolean delete(NodeInfo copy, String key, long version) {
        if (copy == null) return true;
        try {
            sent.increment();
            Object reply = links.send("data", copy.host(), copy.port(), utf8("REPL"), utf8("DEL"), utf8(key), utf8(Long.toString(version)))
                    .get(DELETE_ACK_MILLIS, TimeUnit.MILLISECONDS);
            if (!(reply instanceof RespError)) return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // counted below
        }
        unconfirmedDeletes.increment();
        return false;
    }

    /** The nodes that missed a copy since the last call. */
    Set<String> takeBehind() {
        if (behind.isEmpty()) return Set.of();
        Set<String> taken = Set.copyOf(behind);
        behind.removeAll(taken);
        return taken;
    }
}
