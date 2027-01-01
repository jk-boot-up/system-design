package com.jkbootup.objects.api;

import com.jkbootup.objects.core.DurabilityModel;
import com.jkbootup.objects.core.Stripe;
import com.jkbootup.objects.maintenance.Auditor;
import com.jkbootup.objects.nodes.NodeDirectory;
import com.jkbootup.objects.nodes.ShardStore;
import com.jkbootup.objects.service.ApiException;
import com.jkbootup.objects.store.MetadataStore;
import com.jkbootup.objects.store.MetadataStore.NodeRow;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** For operators, and for people who want to see where their bytes went. A bucket name cannot begin with an underscore, so the paths never meet. */
@RestController
@RequestMapping("/_admin")
class AdminController {
    record StripeView(int part, int stripe, String code, int dataBytes, int shardBytes, List<Integer> nodes, String blob) {}
    record DurabilityView(String scheme, double overhead, int losesUpTo, double nines) {}

    private final MetadataStore metadata;
    private final ShardStore shards;
    private final NodeDirectory nodes;
    private final Auditor auditor;

    AdminController(MetadataStore metadata, ShardStore shards, NodeDirectory nodes, Auditor auditor) {
        this.metadata = metadata;
        this.shards = shards;
        this.nodes = nodes;
        this.auditor = auditor;
    }

    @GetMapping("/nodes") List<NodeRow> nodes() { return metadata.nodes(); }

    @GetMapping("/repairs") MetadataStore.RepairSummary repairs() { return metadata.repairs(); }

    @GetMapping("/layout")
    List<StripeView> layout(@RequestParam String bucket, @RequestParam String key) {
        var b = metadata.bucket(bucket).orElseThrow(ApiException::noSuchBucket);
        var v = metadata.latest(b.id(), key).orElseThrow(ApiException::noSuchKey);
        List<StripeView> out = new ArrayList<>();
        for (var p : metadata.parts(v.id())) for (Stripe s : metadata.stripes(p.blob(), 0, 99)) {
            out.add(new StripeView(p.number(), s.seq(), s.k() + "+" + s.m(), s.dataLength(), s.shardLength(), java.util.Arrays.stream(s.nodes()).boxed().toList(), s.blob().toString()));
        }
        return out;
    }

    /** {@code scrub}: read and check every shard; {@code compact}: give back the space of deleted shards. On all nodes that are up. */
    @PostMapping("/run/{job}")
    Map<Integer, String> run(@PathVariable String job) {
        if (!List.of("scrub", "compact").contains(job)) throw new ApiException(404, "NoSuchJob", "jobs are scrub and compact");
        Map<Integer, String> out = new TreeMap<>();
        for (NodeRow n : metadata.nodes()) {
            if (!n.status().equals("UP")) continue;
            try { out.put(n.id(), shards.run(nodes.ref(n.id()), job)); } catch (IOException e) { out.put(n.id(), "no answer"); }
        }
        return out;
    }

    @PostMapping("/audit") Auditor.Report audit() { return auditor.run(); }

    /** Empties a node before it is taken away. Its shards stay readable until each has a new home. */
    @PostMapping("/nodes/{id}/drain")
    Map<String, Object> drain(@PathVariable int id, @RequestParam(defaultValue = "true") boolean on) {
        if (!metadata.drain(id, on)) throw new ApiException(404, "NoSuchNode", "there is no such node");
        return Map.of("node", id, "draining", on, "shardsToMove", on ? metadata.addRepairsForNode(id, "DRAIN") : 0);
    }

    @GetMapping("/durability")
    List<DurabilityView> durability(@RequestParam(defaultValue = "0.02") double annualFailureRate, @RequestParam(defaultValue = "6") double repairHours) {
        List<DurabilityView> out = new ArrayList<>();
        for (int[] c : new int[][] {{1, 0}, {1, 1}, {1, 2}, {4, 2}, {6, 3}, {10, 4}}) {
            double p = DurabilityModel.annualLossProbability(c[0], c[1], annualFailureRate, repairHours);
            out.add(new DurabilityView(c[0] + "+" + c[1], DurabilityModel.overhead(c[0], c[1]), c[1], Math.round(DurabilityModel.nines(p) * 100) / 100.0));
        }
        return out;
    }
}
