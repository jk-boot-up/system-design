package com.jkbootup.objects.service;

import com.jkbootup.objects.ObjectsProperties;
import com.jkbootup.objects.core.Layout;
import com.jkbootup.objects.core.MemoryBudget;
import com.jkbootup.objects.core.Placement;
import com.jkbootup.objects.core.ReedSolomon;
import com.jkbootup.objects.core.Stripe;
import com.jkbootup.objects.nodes.NodeDirectory;
import com.jkbootup.objects.nodes.ShardStore;
import com.jkbootup.objects.nodes.ShardStore.ShardId;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32C;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Cuts a stream into stripes, codes each and sends its shards to different nodes. While one stripe travels, the next is being read. */
@Component
public class BlobWriter {
    private static final Logger LOG = LoggerFactory.getLogger(BlobWriter.class);
    private static final int STRIPES_IN_FLIGHT = 2;
    private final ShardStore shards;
    private final NodeDirectory nodes;
    private final MemoryBudget budget;
    private final ObjectsProperties props;
    private final Layout layout;
    private final MeterRegistry metrics;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    BlobWriter(ShardStore shards, NodeDirectory nodes, MemoryBudget budget, ObjectsProperties props, MeterRegistry metrics) {
        this.shards = shards;
        this.nodes = nodes;
        this.budget = budget;
        this.props = props;
        this.layout = props.layout();
        this.metrics = metrics;
    }

    /** {@code expected}: the announced length or -1. Returns when every stripe is safe on enough nodes. */
    public List<Stripe> write(UUID blob, InputStream in, long expected) throws IOException {
        ArrayDeque<Future<Stripe>> running = new ArrayDeque<>();
        List<Stripe> done = new ArrayList<>();
        try {
            long left = expected < 0 ? Long.MAX_VALUE : expected;
            for (int seq = 0; ; seq++) {
                int room = (int) Math.min(layout.stripeBytes(), Math.max(left, 1));
                // Data and parity together. A small object asks for little, so a flood of thumbnails is not held up by the size of a full stripe.
                MemoryBudget.Lease lease = budget.acquire((long) room * (layout.k() + layout.m()) / layout.k());
                boolean handedOver = false;
                try {
                    byte[] data = new byte[Math.ceilDiv(room, layout.k()) * layout.k()];
                    int n = in.readNBytes(data, 0, room);
                    left -= n;
                    if (n == 0) break;
                    int number = seq;
                    running.add(pool.submit(() -> { try (lease) { return store(blob, number, data, n); } }));
                    handedOver = true;
                    if (n < room || left == 0) break;
                } finally {
                    if (!handedOver) lease.close();
                }
                if (running.size() == STRIPES_IN_FLIGHT) done.add(await(running.remove()));
            }
            while (!running.isEmpty()) done.add(await(running.remove()));
            return done;
        } finally {
            for (var f : running) f.cancel(false);
        }
    }

    private static Stripe await(Future<Stripe> f) throws IOException {
        try {
            return f.get();
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case ApiException a -> throw a;
                case RuntimeException r -> throw r;
                default -> throw new IOException(e.getCause());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    private record Sent(int shard, int node) {}

    private Stripe store(UUID blob, int seq, byte[] data, int length) throws InterruptedException {
        ReedSolomon code = layout.codeFor(length);
        int shardLength = Layout.shardLength(length, code.k), n = code.total(), quorum = code.k + 1;
        byte[][] parity = code.encode(data, shardLength);          // bytes behind the end of the data are zero and count as data
        Placement.Choice choice = Placement.choose(blob, seq, nodes.writable(), n, maxPerZone(code));
        if (choice.nodes().size() < quorum) throw new ApiException(503, "ServiceUnavailable", "too few storage nodes are up to keep the data safe");
        if (!choice.spread()) metrics.counter("objects.stripes.weak.spread").increment();
        int[] crcs = new int[n], home = new int[n];
        for (int i = 0; i < n; i++) crcs[i] = i < code.k ? crc(data, i * shardLength, shardLength) : crc(parity[i - code.k], 0, shardLength);
        Queue<Placement.Node> spares = new ConcurrentLinkedQueue<>(choice.spares());
        BlockingQueue<Sent> results = new ArrayBlockingQueue<>(n);
        int sending = choice.nodes().size();
        for (int i = 0; i < sending; i++) {
            int shard = i;
            pool.execute(() -> results.add(new Sent(shard, send(choice.nodes().get(shard), spares, new ShardId(blob, seq, shard),
                    shard < code.k ? data : parity[shard - code.k], shard < code.k ? shard * shardLength : 0, shardLength, crcs[shard]))));
        }
        int stored = 0;
        long deadline = System.nanoTime() + props.nodeTimeout().toNanos() * 2, grace = Long.MAX_VALUE;
        for (int answers = 0; answers < sending; answers++) {
            // With k + 1 shards safe, one node may still fail without loss. From here on a slow node gets a short grace, not the full timeout.
            if (stored >= quorum && grace == Long.MAX_VALUE) grace = System.nanoTime() + props.stragglerGrace().toNanos();
            Sent s = results.poll(Math.min(deadline, grace) - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (s == null) break;
            if (s.node != 0) { home[s.shard] = s.node; stored++; }
        }
        if (stored < quorum) throw new ApiException(503, "ServiceUnavailable", "only " + stored + " of " + n + " shards could be stored; send the object again");
        if (stored < n) metrics.counter("objects.stripes.incomplete").increment();
        return new Stripe(blob, seq, code.k, code.m, length, shardLength, home, crcs);
    }

    /**
     * Tries the chosen node, then spares, then the chosen node once more: with few nodes there may be no spare, and most failures are a full queue or a busy
     * moment and not a dead machine. A put may be repeated without harm. Returns the node that has the shard, or 0.
     */
    private int send(Placement.Node first, Queue<Placement.Node> spares, ShardId id, byte[] data, int offset, int length, int crc) {
        boolean again = false;
        for (Placement.Node n = first; n != null; ) {
            try {
                shards.put(nodes.ref(n.id()), id, data, offset, length, crc, false);
                nodes.trust(n.id());
                return n.id();
            } catch (IOException | RuntimeException e) {
                nodes.doubt(n.id());
                metrics.counter("objects.node.errors", "node", Integer.toString(n.id()), "op", "put").increment();
                LOG.warn("node {} did not take shard {}: {}", n.id(), id, e.toString());
            }
            n = spares.poll();
            if (n == null && !again) { n = first; again = true; }
        }
        return 0;
    }

    /** A zone may hold as many shards of a stripe as the code can lose; full copies go to different zones where there are enough. */
    static int maxPerZone(ReedSolomon code) { return code.k == 1 ? 1 : code.m; }

    static int crc(byte[] b, int offset, int length) {
        CRC32C c = new CRC32C();
        c.update(b, offset, length);
        return (int) c.getValue();
    }
}
