package com.jkbootup.objects.service;

import com.jkbootup.objects.ObjectsProperties;
import com.jkbootup.objects.core.ReedSolomon;
import com.jkbootup.objects.core.Stripe;
import com.jkbootup.objects.nodes.NodeDirectory;
import com.jkbootup.objects.nodes.ShardStore;
import com.jkbootup.objects.nodes.ShardStore.ShardGone;
import com.jkbootup.objects.nodes.ShardStore.ShardId;
import com.jkbootup.objects.store.MetadataStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Reads parts of one stripe. The healthy way asks only the data shards that cover the range and copies their bytes. When a shard is missing, damaged or
 * just slow, it asks for others until any k are there and computes what is missing: the caller does not notice, apart from some milliseconds.
 */
@Component
public class StripeReader {
    private final ShardStore shards;
    private final NodeDirectory nodes;
    private final MetadataStore metadata;
    private final ObjectsProperties props;
    private final MeterRegistry metrics;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    StripeReader(ShardStore shards, NodeDirectory nodes, MetadataStore metadata, ObjectsProperties props, MeterRegistry metrics) {
        this.shards = shards;
        this.nodes = nodes;
        this.metadata = metadata;
        this.props = props;
        this.metrics = metrics;
    }

    private record Got(int shard, byte[] data) {}

    /** Bytes {@code from} (included) to {@code to} (excluded) of the stripe's data. */
    public byte[] read(Stripe s, int from, int to) throws IOException {
        List<Integer> direct = new ArrayList<>();
        if (s.k() == 1) {                                         // copies: any of them will do, so spread the readers over them
            int start = ThreadLocalRandom.current().nextInt(s.nodes().length);
            for (int i = 0; i < s.nodes().length && direct.isEmpty(); i++) if (usable(s, (start + i) % s.nodes().length)) direct.add((start + i) % s.nodes().length);
            if (direct.isEmpty()) direct.add(0);
        } else {
            for (int i = from / s.shardLength(); i <= (to - 1) / s.shardLength(); i++) direct.add(i);
        }
        byte[][] have = new byte[s.nodes().length][];
        boolean healthy = direct.stream().allMatch(i -> usable(s, i));
        if (!gather(s, have, direct, healthy, direct.size())) {
            metrics.counter("objects.reads.degraded").increment();
            if (count(have) < s.k()) throw new IOException("stripe " + s.blob() + "/" + s.seq() + ": only " + count(have) + " of the " + s.k() + " shards needed can be read");
            new ReedSolomon(s.k(), s.m()).reconstruct(have, s.shardLength());
        }
        byte[] out = new byte[to - from];
        for (int at = from; at < to; ) {
            int i = at / s.shardLength(), inShard = at % s.shardLength(), n = Math.min(to - at, s.shardLength() - inShard);
            byte[] source = have[s.k() == 1 && have[i] == null ? direct.getFirst() : i];
            System.arraycopy(source, inShard, out, at - from, n);
            at += n;
        }
        return out;
    }

    /** Any k shards of the stripe, without the one that is to be rebuilt. For the repair. */
    public byte[][] readForRepair(Stripe s, int without) throws IOException {
        byte[][] have = new byte[s.nodes().length][];
        List<Integer> others = new ArrayList<>();
        for (int i = 0; i < have.length; i++) if (i != without && s.nodes()[i] != 0) others.add(i);
        gather(s, have, others.subList(0, Math.min(s.k(), others.size())), true, s.k());
        have[without] = null;
        if (count(have) < s.k()) throw new IOException("only " + count(have) + " of the " + s.k() + " shards needed can be read");
        return have;
    }

    /** Returns true when all of {@code wanted} came; otherwise {@code have} holds what could be had, at least k shards if that was possible. */
    private boolean gather(Stripe s, byte[][] have, List<Integer> wanted, boolean healthy, int enough) {
        LinkedBlockingQueue<Got> results = new LinkedBlockingQueue<>();
        ArrayDeque<Integer> reserve = new ArrayDeque<>();
        for (int i = 0; i < have.length; i++) if (!wanted.contains(i) && s.nodes()[i] != 0) { if (usable(s, i)) reserve.addFirst(i); else reserve.addLast(i); }
        int running = 0;
        for (int i : wanted) if (healthy || usable(s, i)) { fetch(s, i, results); running++; }
        boolean widened = false;
        long deadline = System.nanoTime() + props.nodeTimeout().toNanos() * 2;
        while (true) {
            if (!widened && count(have) == enough && wanted.stream().allMatch(i -> have[i] != null)) return true;
            if (widened && (count(have) >= s.k() || running == 0)) return wanted.stream().allMatch(i -> have[i] != null);
            boolean failed = !widened && running < wanted.size() - count(have);
            Got g = null;
            if (!failed) {
                long wait = widened ? deadline - System.nanoTime() : props.hedgeAfter().toNanos();
                try {
                    g = results.poll(wait, TimeUnit.NANOSECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
                if (g == null && widened) return false;
            }
            if (g != null) {
                running--;
                if (g.data != null) have[g.shard] = g.data;
                else if (widened && !reserve.isEmpty()) { fetch(s, reserve.poll(), results); running++; }
                continue;
            }
            // A shard failed or is late. Ask for as many others as could be missing; whichever k come first win.
            widened = true;
            if (!failed) metrics.counter("objects.reads.hedged").increment();
            for (int need = s.k() - count(have); need > 0 && !reserve.isEmpty(); need--) { fetch(s, reserve.poll(), results); running++; }
        }
    }

    private void fetch(Stripe s, int i, LinkedBlockingQueue<Got> results) {
        pool.execute(() -> {
            byte[] data = null;
            int node = s.nodes()[i];
            var ref = nodes.ref(node);
            try {
                if (ref != null) {
                    data = shards.get(ref, new ShardId(s.blob(), s.seq(), i));
                    nodes.trust(node);
                    if (data.length != s.shardLength() || BlobWriter.crc(data, 0, data.length) != s.crcs()[i]) throw new ShardGone("the node delivered other bytes than were stored", true);
                }
            } catch (ShardGone e) {
                data = null;
                metrics.counter("objects.shards.bad", "kind", e.corrupt ? "corrupt" : "missing").increment();
                report(s, i, e.corrupt ? "CORRUPT" : "MISSING");
            } catch (IOException e) {
                data = null;
                nodes.doubt(node);
                metrics.counter("objects.node.errors", "node", Integer.toString(node), "op", "get").increment();
            } finally {
                results.add(new Got(i, data));
            }
        });
    }

    /** A read that finds damage asks for its repair, long before the next scrub or audit comes by. */
    private void report(Stripe s, int shard, String reason) {
        try {
            metadata.addRepair(s.blob(), s.seq(), shard, reason, s.m() - s.missing() - 1);
        } catch (DataAccessException e) {
            metrics.counter("objects.repairs.unreported").increment();        // the read itself must not fail for this
        }
    }

    private boolean usable(Stripe s, int i) { return s.nodes()[i] != 0 && nodes.usable(s.nodes()[i]); }

    private static int count(byte[][] have) {
        int n = 0;
        for (byte[] b : have) if (b != null) n++;
        return n;
    }
}
