package com.jkbootup.cache.node;

import static com.jkbootup.cache.client.NodeConnection.utf8;

import com.jkbootup.cache.cluster.ClusterMap;
import com.jkbootup.cache.cluster.NodeInfo;
import com.jkbootup.cache.node.Membership.Outgoing;
import com.jkbootup.cache.store.CacheStore;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Puts the parts of a node together: the store, the membership with its messages, the copies, and the two servers.
 *
 * <p>The request path never waits for the membership: after each step it gets a new {@link View}, one immutable object behind one
 * volatile field.
 */
public final class CacheNode implements AutoCloseable {
    /** What a request needs to know about the cluster. */
    record View(ClusterMap map, long servingUntil) {
        boolean serving() {
            return millis() <= servingUntil;
        }
    }

    final NodeConfig config;
    final NodeInfo self;
    final CacheStore store;
    final HotKeys hotKeys;
    final Metrics metrics = new Metrics();
    final Replicator replicator;
    final Rebalancer rebalancer;

    private final PeerLinks links;
    private final Membership membership;
    private final RespServer server;
    private final AdminServer admin;
    private final ScheduledExecutorService timer = Executors.newScheduledThreadPool(2, Thread.ofPlatform().daemon().name("node-timer-", 0).factory());
    private final ExecutorService mover = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("node-mover").factory());
    private volatile View view = new View(ClusterMap.NONE, Long.MIN_VALUE);
    private volatile boolean cutOff;
    private long servingSince;
    private boolean leaving;

    public CacheNode(NodeConfig config) throws IOException {
        this.config = config;
        this.self = new NodeInfo(config.id(), config.host(), config.port(), System.currentTimeMillis());
        this.store = CacheStore.create(config.capacityBytes(), config.segments(), config.policy());
        this.hotKeys = new HotKeys(config.hotKeyPerSecond());
        this.links = new PeerLinks(config.password());
        this.replicator = new Replicator(links);
        this.rebalancer = new Rebalancer(store, replicator);
        this.membership = new Membership(self, config.voters(), config.membership(), millis(), () -> System.currentTimeMillis() / 1000);
        this.server = new RespServer(config, new CommandHandler(this), metrics);
        this.admin = new AdminServer(this, config.adminPort());
        timer.scheduleWithFixedDelay(guard(() -> step(() -> membership.tick(millis()))), 0, 50, TimeUnit.MILLISECONDS);
        timer.scheduleWithFixedDelay(guard(store::tick), 250, 250, TimeUnit.MILLISECONDS);
        timer.scheduleWithFixedDelay(guard(hotKeys::rotate), 1, 1, TimeUnit.SECONDS);
        timer.scheduleWithFixedDelay(guard(this::repair), 1, 1, TimeUnit.SECONDS);
        Log.info("started", "address", self.address(), "capacityBytes", config.capacityBytes(), "policy", config.policy());
    }

    static long millis() {
        return System.nanoTime() / 1_000_000;
    }

    View view() {
        return view;
    }

    // ---------- membership ----------

    /** Every touch of the membership goes through here: one at a time, then publish what changed, then send. */
    private List<Outgoing> step(java.util.function.Supplier<List<Outgoing>> action) {
        List<Outgoing> out;
        synchronized (membership) {
            ClusterMap before = membership.map();
            out = action.get();
            ClusterMap after = membership.map();
            view = new View(after, membership.servingUntil());
            noticeCutOff();
            if (after.epoch() != before.epoch()) changed(before, after);
        }
        for (Outgoing o : out)
            if (!(o.message() instanceof Membership.Pong) && !(o.message() instanceof Membership.Vote)) Thread.ofVirtual().start(() -> transmit(o));
        return out;
    }

    /** A message from another node; the answer goes back on the same connection. */
    String gossip(String text) {
        return step(() -> membership.receive(millis(), GossipCodec.decode(text))).stream().map(Outgoing::message)
                .filter(m -> m instanceof Membership.Pong || m instanceof Membership.Vote).findFirst().map(GossipCodec::encode).orElse("");
    }

    private void transmit(Outgoing o) {
        try {
            Object reply = links.send("cluster", o.to().host(), o.to().port(), utf8("GOSSIP"), utf8(GossipCodec.encode(o.message())))
                    .get(config.membership().suspectAfter(), TimeUnit.MILLISECONDS);
            if (reply instanceof byte[] b && b.length > 0) step(() -> membership.receive(millis(), GossipCodec.decode(new String(b))));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // silence is the message: the membership draws its conclusions from what does not arrive
        }
    }

    /** Remembers that this node could not hear a majority for a while, until it has been well for two seconds. */
    private void noticeCutOff() {
        long now = millis();
        if (!view.serving()) {
            if (view.map().contains(self)) cutOff = true;
            servingSince = 0;
        } else if (servingSince == 0) {
            servingSince = now;
        } else if (now - servingSince > 2000) {
            cutOff = false;
        }
    }

    private void changed(ClusterMap before, ClusterMap after) {
        Log.info("map-changed", "epoch", after.epoch(), "nodes", String.join(",", after.nodes().stream().map(NodeInfo::id).toList()));
        // While this node was away, others answered for its keys, and deletes went to them. Nothing that it still has can be trusted.
        if ((cutOff || !after.contains(self)) && !leaving && before.epoch() > 0) {
            Log.warn("forgetting-everything", "entries", store.size());
            store.clear();
            cutOff = false;
        }
        mover.execute(guard(() -> {
            long start = millis(), count = rebalancer.moved.sum();
            rebalancer.onChange(before, after, self);
            Log.info("rebalanced", "epoch", after.epoch(), "moved", rebalancer.moved.sum() - count, "millis", millis() - start);
        }));
    }

    private void repair() {
        Set<String> behind = replicator.takeBehind();
        if (!behind.isEmpty()) mover.execute(guard(() -> rebalancer.repair(view.map(), self, behind)));
    }

    private static Runnable guard(Runnable r) {
        return () -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                Log.warn("task-failed", "error", e.toString());      // a scheduled task that throws would never run again
            }
        };
    }

    // ---------- the end ----------

    /** Leaves in order: tells the others, hands the entries to the new owners, then stops. */
    public void leaveAndClose() {
        try {
            synchronized (membership) {
                leaving = true;
            }
            step(() -> membership.leave(millis()));
            long deadline = millis() + 3000;
            while (view.map().contains(self) && millis() < deadline) {
                Thread.sleep(50);
                step(() -> membership.leave(millis()));
            }
            mover.shutdown();
            boolean done = mover.awaitTermination(15, TimeUnit.SECONDS);
            Log.info("left", "handedOver", done, "moved", rebalancer.moved.sum());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            close();
        }
    }

    /** Stops at once, like a crash: for the others this node just goes silent. */
    @Override
    public void close() {
        timer.shutdownNow();
        mover.shutdownNow();
        server.close();
        admin.close();
        links.close();
    }
}
