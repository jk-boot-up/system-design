package com.jkbootup.objects.maintenance;

import com.jkbootup.objects.ObjectsProperties;
import com.jkbootup.objects.core.MemoryBudget;
import com.jkbootup.objects.core.Placement;
import com.jkbootup.objects.core.ReedSolomon;
import com.jkbootup.objects.core.Stripe;
import com.jkbootup.objects.nodes.NodeDirectory;
import com.jkbootup.objects.nodes.ShardStore;
import com.jkbootup.objects.nodes.ShardStore.ShardId;
import com.jkbootup.objects.service.StripeReader;
import com.jkbootup.objects.store.MetadataStore;
import com.jkbootup.objects.store.MetadataStore.RepairTask;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.CRC32C;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Brings stripes back to full strength. Every gateway may run it: tasks are claimed row by row, and the stripe row changes only from the node that was seen
 * at the start. A repair that dies in the middle leaves at worst one shard too many, which the audit removes.
 */
@Component
public class Repairer {
    private static final Logger LOG = LoggerFactory.getLogger(Repairer.class);
    private static final Duration LEASE = Duration.ofSeconds(60);

    private final MetadataStore metadata;
    private final StripeReader reader;
    private final ShardStore shards;
    private final NodeDirectory nodes;
    private final MemoryBudget budget;
    private final MeterRegistry metrics;
    private final int parallelism;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    Repairer(MetadataStore metadata, StripeReader reader, ShardStore shards, NodeDirectory nodes, MemoryBudget budget, MeterRegistry metrics, ObjectsProperties props) {
        this.metadata = metadata;
        this.reader = reader;
        this.shards = shards;
        this.nodes = nodes;
        this.budget = budget;
        this.metrics = metrics;
        this.parallelism = props.repairParallelism();
    }

    /** Works until nothing is due. Few at a time: a repair competes with users for the same disks. */
    public int runDue() {
        int done = 0;
        while (true) {
            List<RepairTask> tasks = metadata.claimRepairs(parallelism, LEASE);
            if (tasks.isEmpty()) return done;
            List<Future<Boolean>> running = new ArrayList<>();
            for (RepairTask t : tasks) running.add(pool.submit(() -> attempt(t)));
            for (var f : running) {
                try {
                    if (f.get()) done++;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return done;
                } catch (java.util.concurrent.ExecutionException e) {
                    LOG.error("repair ended unexpectedly", e.getCause());
                }
            }
        }
    }

    private boolean attempt(RepairTask t) {
        try {
            String result = repair(t);
            metrics.counter("objects.repairs", "result", result).increment();
            return result.equals("moved") || result.equals("in_place");
        } catch (IOException | RuntimeException e) {
            metrics.counter("objects.repairs", "result", "failed").increment();
            LOG.warn("repair of {}/{}/{} failed, attempt {}: {}", t.blob(), t.seq(), t.shard(), t.attempts(), e.getMessage());
            metadata.postponeRepair(t, Duration.ofSeconds(Math.min(300, 1L << Math.min(8, t.attempts()))));
            return false;
        }
    }

    private String repair(RepairTask t) throws IOException {
        List<Stripe> found = metadata.stripes(t.blob(), t.seq(), t.seq());
        if (found.isEmpty()) { metadata.dropRepair(t); return "gone"; }
        Stripe s = found.getFirst();
        ShardId id = new ShardId(t.blob(), t.seq(), t.shard());
        int old = s.nodes()[t.shard()];
        boolean draining = nodes.all().stream().anyMatch(n -> n.id() == old && n.draining());
        boolean oldAnswers = old != 0 && nodes.usable(old);
        boolean intact = oldAnswers && shards.check(nodes.ref(old), List.of(id)).isEmpty();
        if (intact && !draining) { metadata.dropRepair(t); return "not_needed"; }        // the node came back before anybody copied its data

        try (var lease = budget.acquire((long) (s.k() + 1) * s.shardLength())) {
            byte[] shard = intact ? shards.get(nodes.ref(old), id) : null;                // moving off a healthy node: copy, do not compute
            if (shard == null) {
                byte[][] have = reader.readForRepair(s, t.shard());
                new ReedSolomon(s.k(), s.m()).reconstruct(have, s.shardLength());
                shard = have[t.shard()];
            }
            CRC32C crc = new CRC32C();
            crc.update(shard);
            if ((int) crc.getValue() != s.crcs()[t.shard()]) throw new IOException("the rebuilt shard differs from the one that was stored");      // never write a wrong shard
            if (oldAnswers && !draining) {                                                // damaged or missing on a living node: put it back there
                shards.put(nodes.ref(old), id, shard, 0, shard.length, s.crcs()[t.shard()], true);
                metadata.dropRepair(t);
                return "in_place";
            }
            int target = target(s, t.shard());
            shards.put(nodes.ref(target), id, shard, 0, shard.length, s.crcs()[t.shard()], true);
            metrics.counter("objects.repair.bytes").increment(shard.length);
            if (!metadata.finishRepair(t, old, target)) {
                if (!metadata.unwanted(target, List.of(id)).isEmpty()) shards.delete(nodes.ref(target), id);
                return "overtaken";
            }
            if (intact) shards.delete(nodes.ref(old), id);
            return "moved";
        }
    }

    private int target(Stripe s, int shard) throws IOException {
        Set<Integer> exclude = new HashSet<>();
        List<String> zones = new ArrayList<>();
        for (int i = 0; i < s.nodes().length; i++) {
            if (s.nodes()[i] == 0) continue;
            exclude.add(s.nodes()[i]);
            if (i != shard) zones.add(nodes.zone(s.nodes()[i]));
        }
        var choice = Placement.choose(s.blob(), s.seq(), nodes.writable(), 1, s.k() == 1 ? 1 : s.m(), exclude, zones);
        if (choice.nodes().isEmpty()) throw new IOException("no free node without a shard of this stripe");
        return choice.nodes().getFirst().id();
    }
}
