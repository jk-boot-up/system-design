package com.jkbootup.objects.nodes;

import com.jkbootup.objects.core.Placement;
import com.jkbootup.objects.nodes.ShardStore.StorageNodeRef;
import com.jkbootup.objects.store.MetadataStore;
import com.jkbootup.objects.store.MetadataStore.NodeRow;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Which nodes can this gateway use right now? The shared answer comes from the database once a second. A failed call adds a private, short doubt on top, so
 * that the next requests do not wait for the same dead node during the seconds before everybody knows.
 */
@Component
public class NodeDirectory {
    private static final Duration DOUBT = Duration.ofSeconds(3);
    private final MetadataStore metadata;
    private final Clock clock;
    private final Map<Integer, Instant> doubted = new ConcurrentHashMap<>();
    private volatile Map<Integer, NodeRow> nodes = Map.of();

    NodeDirectory(MetadataStore metadata, Clock clock) {
        this.metadata = metadata;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${objects.watch-every}")
    public void refresh() {
        try {
            nodes = metadata.nodes().stream().collect(Collectors.toUnmodifiableMap(NodeRow::id, Function.identity()));
        } catch (DataAccessException e) {
            if (nodes.isEmpty()) throw e;                  // else keep the last view: better a second old than none
        }
    }

    private Map<Integer, NodeRow> view() {
        if (nodes.isEmpty()) refresh();
        return nodes;
    }

    public void doubt(int node) { doubted.put(node, clock.instant().plus(DOUBT)); }

    public void trust(int node) { doubted.remove(node); }

    public boolean usable(int node) {
        NodeRow n = view().get(node);
        Instant until = doubted.get(node);
        return n != null && n.status().equals("UP") && (until == null || clock.instant().isAfter(until));
    }

    public StorageNodeRef ref(int node) {
        NodeRow n = view().get(node);
        return n == null ? null : new StorageNodeRef(n.id(), n.url());
    }

    public String zone(int node) { return view().containsKey(node) ? view().get(node).zone() : ""; }

    /** Nodes that take new shards: alive, not being emptied, and with at least 5% of their disk free. */
    public List<Placement.Node> writable() {
        return view().values().stream().filter(n -> usable(n.id()) && !n.draining() && (n.capacity() == 0 || n.used() < n.capacity() * 0.95))
                .map(n -> new Placement.Node(n.id(), n.zone(), n.weight())).toList();
    }

    public List<NodeRow> all() { return view().values().stream().sorted(java.util.Comparator.comparingInt(NodeRow::id)).toList(); }
}
