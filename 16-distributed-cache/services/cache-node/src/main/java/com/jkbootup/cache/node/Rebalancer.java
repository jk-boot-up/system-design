package com.jkbootup.cache.node;

import com.jkbootup.cache.cluster.ClusterMap;
import com.jkbootup.cache.cluster.NodeInfo;
import com.jkbootup.cache.resp.RespError;
import com.jkbootup.cache.store.CacheStore;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

/**
 * Moves entries to where a new map wants them: to a node that joined, to a node that came back empty, and to the next holder of the
 * copy after a node died. Requests do not wait for it. Until an entry has arrived the new owner simply does not have it, which is an
 * ordinary miss, and versions make sure that an entry that arrives late never replaces a newer one.
 */
final class Rebalancer {
    private static final int BATCH = 256;

    private final CacheStore store;
    private final Replicator replicator;
    private Set<String> foreignBefore = Set.of();
    final LongAdder moved = new LongAdder(), dropped = new LongAdder();

    Rebalancer(CacheStore store, Replicator replicator) {
        this.store = store;
        this.replicator = replicator;
    }

    /** Which nodes need this key from {@code self}? Exactly one old holder answers: the owner, or the copy when the owner is gone. */
    static List<NodeInfo> targets(ClusterMap before, ClusterMap after, NodeInfo self, String key) {
        NodeInfo oldPrimary = before.primary(key), oldReplica = before.replica(key);
        boolean responsible = self.equals(oldPrimary) || (self.equals(oldReplica) && !after.contains(oldPrimary));
        if (!responsible) return List.of();
        List<NodeInfo> to = new ArrayList<>(2);
        for (NodeInfo n : new NodeInfo[]{after.primary(key), after.replica(key)})
            if (n != null && !n.equals(oldPrimary) && !n.equals(oldReplica)) to.add(n);
        return to;
    }

    /** Runs after every change of the map, on its own thread. */
    void onChange(ClusterMap before, ClusterMap after, Supplier<ClusterMap> current, NodeInfo self) {
        for (int i = 0; i < store.segmentCount(); i++) {
            List<CompletableFuture<Object>> batch = new ArrayList<>();
            List<String> leave = new ArrayList<>();
            for (String key : store.keysOfSegment(i)) {
                for (NodeInfo to : targets(before, after, self, key)) send(batch, to, key);
                // Only what was ours before. An entry that was never ours came from a node that knows a newer map than we do: keep it.
                if (holds(before, self, key) && !holds(after, self, key) && !holds(current.get(), self, key)) leave.add(key);
                if (batch.size() >= BATCH) await(batch);
            }
            await(batch);
            for (String key : leave) {              // only after they have arrived elsewhere
                store.forget(key);
                dropped.increment();
            }
        }
    }

    static boolean holds(ClusterMap map, NodeInfo self, String key) {
        return self.equals(map.primary(key)) || self.equals(map.replica(key));
    }

    /**
     * Forgets entries that belong to others and came here by a map that never reached us. An entry has to be foreign in two rounds, so
     * that one which is only ahead of its map is spared. Left alone it would be harmless until the key becomes ours again, and then old.
     */
    void sweep(ClusterMap map, NodeInfo self) {
        if (!map.contains(self)) return;
        Set<String> foreign = new HashSet<>();
        for (int i = 0; i < store.segmentCount(); i++)
            for (String key : store.keysOfSegment(i))
                if (!holds(map, self, key)) {
                    if (foreignBefore.contains(key)) {
                        store.forget(key);
                        dropped.increment();
                    } else {
                        foreign.add(key);
                    }
                }
        foreignBefore = foreign;
    }

    /** Sends everything again to nodes that missed something. */
    void repair(ClusterMap map, NodeInfo self, Set<String> behind) {
        for (int i = 0; i < store.segmentCount(); i++) {
            List<CompletableFuture<Object>> batch = new ArrayList<>();
            for (String key : store.keysOfSegment(i)) {
                NodeInfo copy = map.replica(key);
                if (copy != null && behind.contains(copy.id()) && Objects.equals(self, map.primary(key))) send(batch, copy, key);
                if (batch.size() >= BATCH) await(batch);
            }
            await(batch);
        }
    }

    private void send(List<CompletableFuture<Object>> batch, NodeInfo to, String key) {
        CacheStore.Value v = store.peek(key);
        if (v != null) batch.add(replicator.sendSet(to, key, v));
    }

    /** Waiting for each batch keeps the move from filling the receiver's queue; live traffic shares the same link. */
    private void await(List<CompletableFuture<Object>> batch) {
        for (CompletableFuture<Object> f : batch)
            try {
                if (!(f.get(2, TimeUnit.SECONDS) instanceof RespError)) moved.increment();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                // the receiver will load this key from the database when somebody asks for it
            }
        batch.clear();
    }
}
