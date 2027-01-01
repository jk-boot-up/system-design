package com.jkbootup.scheduler.api;

import com.jkbootup.scheduler.node.SchedulerNode;
import com.jkbootup.scheduler.node.TriggerLoop;
import com.jkbootup.scheduler.store.ShardStore;
import com.jkbootup.scheduler.store.TaskStore;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** What the dashboard shows: who owns which shard, the wheel of this node, and how much work waits. */
@RestController
class ClusterController {
    record NodeView(String id, long clockSkewMs, double clockErrorMs, int shards, int timers, int firing, int[] levels, int[] hands, List<String> slots) {}

    record ClusterView(List<String> nodes, List<ShardStore.Lease> shards, TaskStore.Depth tasks, NodeView thisNode) {}

    private final ShardStore shards;
    private final TaskStore tasks;
    private final ObjectProvider<SchedulerNode> node;

    ClusterController(ShardStore shards, TaskStore tasks, ObjectProvider<SchedulerNode> node) { this.shards = shards; this.tasks = tasks; this.node = node; }

    @GetMapping("/v1/cluster")
    ClusterView cluster() {
        SchedulerNode n = node.getIfAvailable();
        TriggerLoop.View w = n == null ? null : n.wheel();
        return new ClusterView(shards.liveNodes(), shards.all(), tasks.depth(), n == null ? null
                : new NodeView(n.id(), n.clock().wallSkewMillis(), n.clock().errorMillis(), n.ownedShards().size(), w.timers(), w.firing(), w.levels(), w.hands(), Arrays.stream(w.occupied()).mapToObj(ClusterController::bits).toList()));
    }

    /** One character per slot, slot 0 in front. A 64-bit number would lose its low bits in JavaScript. */
    private static String bits(long mask) {
        StringBuilder s = new StringBuilder(64);
        for (int i = 0; i < 64; i++) s.append(mask >>> i & 1);
        return s.toString();
    }
}
