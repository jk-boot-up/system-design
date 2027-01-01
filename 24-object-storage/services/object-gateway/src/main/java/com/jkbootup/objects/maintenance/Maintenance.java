package com.jkbootup.objects.maintenance;

import com.jkbootup.objects.ObjectsProperties;
import com.jkbootup.objects.core.Stripe;
import com.jkbootup.objects.nodes.NodeDirectory;
import com.jkbootup.objects.nodes.ShardStore;
import com.jkbootup.objects.nodes.ShardStore.ShardId;
import com.jkbootup.objects.nodes.ShardStore.StorageNodeRef;
import com.jkbootup.objects.store.MetadataStore;
import com.jkbootup.objects.store.MetadataStore.GcTask;
import com.jkbootup.objects.store.MetadataStore.NodeRow;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The clockwork behind the scenes: watches nodes, repairs, cleans, audits. {@code objects.maintenance=false} turns the schedule off in pods that serve users. */
@Component
public class Maintenance {
    private static final Logger LOG = LoggerFactory.getLogger(Maintenance.class);
    private final MetadataStore metadata;
    private final ShardStore shards;
    private final NodeDirectory nodes;
    private final Repairer repairer;
    private final Auditor auditor;
    private final ObjectsProperties props;
    private final MeterRegistry metrics;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    Maintenance(MetadataStore metadata, ShardStore shards, NodeDirectory nodes, Repairer repairer, Auditor auditor, ObjectsProperties props, MeterRegistry metrics) {
        this.metadata = metadata;
        this.shards = shards;
        this.nodes = nodes;
        this.repairer = repairer;
        this.auditor = auditor;
        this.props = props;
        this.metrics = metrics;
    }

    @PostConstruct
    void seed() {
        metadata.seedNodes(props.nodeSeeds());
        nodes.refresh();
        if (!props.maintenance()) return;
        Gauge.builder("objects.repairs.waiting", metadata, m -> m.repairs().waiting()).register(metrics);
        Gauge.builder("objects.repairs.lowest.margin", metadata, m -> m.repairs().mostUrgentMargin()).description("shards that the weakest stripe can still lose; 99: nothing to repair").register(metrics);
        Gauge.builder("objects.gc.waiting", metadata, MetadataStore::gcWaiting).register(metrics);
        Gauge.builder("objects.nodes.up", nodes, d -> d.all().stream().filter(n -> n.status().equals("UP")).count()).register(metrics);
    }

    @Scheduled(fixedDelayString = "${objects.watch-every}")
    void watchOnSchedule() { if (props.maintenance()) watch(); }

    @Scheduled(fixedDelayString = "${objects.repair-every}")
    void repairOnSchedule() {
        if (!props.maintenance()) return;
        collectDamage();
        int n = repairer.runDue();
        if (n > 0) LOG.info("repaired {} shards", n);
    }

    @Scheduled(fixedDelayString = "${objects.clean-every}")
    void cleanOnSchedule() { if (props.maintenance()) clean(); }

    @Scheduled(initialDelayString = "${objects.audit-every}", fixedDelayString = "${objects.audit-every}")
    void auditOnSchedule() { if (props.maintenance() && metadata.claimJob("audit", Duration.ofMinutes(5))) auditor.run(); }

    /** One round of health checks, and the decisions that follow from silence. */
    public void watch() {
        var running = metadata.nodes().stream().map(n -> pool.submit(() -> {
            try {
                var h = shards.health(ref(n));
                metadata.seen(n.id(), h.used(), h.capacity());
                if (!n.status().equals("UP")) LOG.info("node {} is back", n.id());
            } catch (IOException e) {
                LOG.debug("node {} is silent: {}", n.id(), e.getMessage());
            }
        })).toList();
        for (var f : running) {
            try { f.get(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; } catch (java.util.concurrent.ExecutionException e) { LOG.warn("health check failed", e.getCause()); }
        }
        if (metadata.markDown(props.downAfter()) > 0) LOG.warn("a node is silent and gets no new data");
        for (int lost : metadata.markLost(props.lostAfter(), props.parityShards())) LOG.warn("node {} is given up: {} shards to rebuild", lost, metadata.addRepairsForNode(lost, "NODE_LOST"));
        nodes.refresh();
    }

    /** The scrub of a node only finds damage; which stripe needs it, and how badly, is known here. */
    public void collectDamage() {
        for (NodeRow n : nodes.all()) {
            if (!nodes.usable(n.id())) continue;
            try {
                for (ShardId id : shards.corrupt(ref(n))) {
                    List<Stripe> s = metadata.stripes(id.blob(), id.stripe(), id.stripe());
                    if (!s.isEmpty() && s.getFirst().nodes()[id.index()] == n.id()) metadata.addRepair(id.blob(), id.stripe(), id.index(), "CORRUPT", s.getFirst().m() - s.getFirst().missing() - 1);
                }
            } catch (IOException e) {
                nodes.doubt(n.id());
            }
        }
    }

    public int clean() {
        for (UUID upload : metadata.staleUploads(props.uploadTtl())) metadata.abort(upload);
        while (metadata.sweepBlobs(props.pendingTtl(), 200) == 200) { }                 // small transactions, many of them
        int done = 0;
        List<GcTask> tasks;
        while (!(tasks = metadata.claimGc(100, Duration.ofSeconds(30))).isEmpty()) {
            for (GcTask t : tasks) {
                try {
                    shards.deleteBlob(nodes.ref(t.node()), t.blob());
                    metadata.finishGc(t);
                    done++;
                } catch (IOException e) {
                    nodes.doubt(t.node());                                              // the lease ends and the task is tried again
                }
            }
        }
        metadata.trim(Duration.ofDays(7));
        return done;
    }

    private static StorageNodeRef ref(NodeRow n) { return new StorageNodeRef(n.id(), n.url()); }
}
