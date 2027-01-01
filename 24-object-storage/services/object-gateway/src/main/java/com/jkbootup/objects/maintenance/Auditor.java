package com.jkbootup.objects.maintenance;

import com.jkbootup.objects.core.Stripe;
import com.jkbootup.objects.nodes.ShardStore;
import com.jkbootup.objects.nodes.ShardStore.ShardId;
import com.jkbootup.objects.nodes.ShardStore.StorageNodeRef;
import com.jkbootup.objects.store.MetadataStore;
import com.jkbootup.objects.store.MetadataStore.NodeRow;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Compares the two truths: what the metadata says and what the disks hold. Shards that should exist and do not are repaired; shards that exist and should
 * not are deleted. Every crash between two steps ends in one of these two cases, so this one walk covers all of them.
 */
@Component
public class Auditor {
    /** @param silent nodes that could not be asked: about their shards this audit says nothing */
    public record Report(long checked, long missing, long orphans, Set<Integer> silent) {}

    private static final Logger LOG = LoggerFactory.getLogger(Auditor.class);
    private final MetadataStore metadata;
    private final ShardStore shards;

    Auditor(MetadataStore metadata, ShardStore shards) {
        this.metadata = metadata;
        this.shards = shards;
    }

    public Report run() {
        Map<Integer, NodeRow> nodes = new HashMap<>();
        for (NodeRow n : metadata.nodes()) nodes.put(n.id(), n);
        Set<Integer> silent = new TreeSet<>();
        long[] missing = findMissing(nodes, silent);
        long orphans = 0;
        for (NodeRow n : nodes.values()) if (n.status().equals("UP")) orphans += removeOrphans(new StorageNodeRef(n.id(), n.url()), silent); else silent.add(n.id());
        Report r = new Report(missing[0], missing[1], orphans, silent);
        LOG.info("audit: {} shards checked, {} missing, {} orphans removed, nodes that could not be asked: {}", r.checked, r.missing, r.orphans, r.silent);
        return r;
    }

    private long[] findMissing(Map<Integer, NodeRow> nodes, Set<Integer> silent) {
        long checked = 0, missing = 0;
        UUID blob = new UUID(0, 0);
        int seq = -1;
        while (true) {
            List<Stripe> page = metadata.stripesAfter(blob, seq, 500);
            if (page.isEmpty()) return new long[] {checked, missing};
            Map<Integer, List<ShardId>> byNode = new HashMap<>();
            Map<String, Stripe> stripes = new HashMap<>();
            for (Stripe s : page) {
                stripes.put(s.blob() + "/" + s.seq(), s);
                for (int i = 0; i < s.nodes().length; i++) {
                    NodeRow n = nodes.get(s.nodes()[i]);
                    if (n == null || n.status().equals("LOST")) { report(s, i, "NODE_LOST"); missing++; }
                    else if (n.draining()) report(s, i, "DRAIN");
                    else if (n.status().equals("UP")) byNode.computeIfAbsent(n.id(), k -> new ArrayList<>()).add(new ShardId(s.blob(), s.seq(), i));
                }
            }
            for (var e : byNode.entrySet()) {
                try {
                    checked += e.getValue().size();
                    for (ShardId bad : shards.check(new StorageNodeRef(e.getKey(), nodes.get(e.getKey()).url()), e.getValue())) {
                        report(stripes.get(bad.blob() + "/" + bad.stripe()), bad.index(), "MISSING");
                        missing++;
                    }
                } catch (IOException x) {
                    silent.add(e.getKey());
                    LOG.warn("audit: node {} did not answer: {}", e.getKey(), x.toString());                 // no answer is no proof of loss
                }
            }
            blob = page.getLast().blob();
            seq = page.getLast().seq();
        }
    }

    private void report(Stripe s, int shard, String reason) { metadata.addRepair(s.blob(), s.seq(), shard, reason, reason.equals("DRAIN") ? s.m() : s.m() - Math.max(1, s.missing())); }

    private long removeOrphans(StorageNodeRef node, Set<Integer> silent) {
        long removed = 0;
        ShardId after = null;
        try {
            while (true) {
                List<ShardId> page = shards.list(node, after, 1000);
                if (page.isEmpty()) return removed;
                for (ShardId id : metadata.unwanted(node.id(), page)) { shards.delete(node, id); removed++; }
                after = page.getLast();
            }
        } catch (IOException e) {
            silent.add(node.id());
            LOG.warn("audit: node {} did not answer: {}", node.id(), e.toString());
            return removed;
        }
    }
}
