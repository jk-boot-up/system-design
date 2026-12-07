package com.jkbootup.kvstore.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class CoordinatorTest {
    private static final String KEY = "paste:abc";

    private ClusterFixture cluster(int r, int w, boolean sloppy, int hintCapacity) {
        return new ClusterFixture(5, ClusterFixture.config(3, r, w, sloppy), hintCapacity);
    }

    @Test
    void aWrittenValueCanBeReadFromAnyNode() {
        try (var c = cluster(2, 2, true, 100)) {
            c.at("n1").put(KEY, "hello", null, 0);
            for (String node : List.of("n1", "n2", "n3", "n4", "n5")) {
                var r = c.at(node).get(KEY);
                assertThat(r.versions()).extracting(Versioned::value).containsExactly("hello");
            }
        }
    }

    @Test
    void anUnknownKeyIsEmptyNotAnError() {
        try (var c = cluster(2, 2, true, 100)) {
            assertThat(c.at("n1").get("nothing").versions()).isEmpty();
        }
    }

    @Test
    void oneReplicaDownStillAcceptsWritesAndReadsAndTheHintReachesItWhenItReturns() {
        try (var c = cluster(2, 2, true, 100)) {
            List<String> replicas = c.replicasOf(KEY, 3);
            String down = replicas.get(0);
            String coordinatorNode = c.outsideReplicas(KEY, 3);
            c.link(down).down = true;

            var put = c.at(coordinatorNode).put(KEY, "v1", null, 0);
            assertThat(put.replicaAcks()).isEqualTo(2);
            assertThat(put.hintedAcks()).isEqualTo(1);
            assertThat(c.at(coordinatorNode).get(KEY).versions()).extracting(Versioned::value).containsExactly("v1");
            assertThat(c.link(down).node.get(KEY)).isEmpty();                       // the down node has not seen it

            c.link(down).down = false;                                              // it comes back...
            int delivered = 0;
            for (var l : c.links.values()) delivered += l.node.hints().deliver(c.links::get);
            assertThat(delivered).isEqualTo(1);                                     // ...and the stand-in hands the write over
            assertThat(c.link(down).node.get(KEY)).extracting(Versioned::value).containsExactly("v1");
            assertThat(c.links.values().stream().mapToInt(l -> l.node.hints().size()).sum()).isZero();
        }
    }

    @Test
    void hintsForANodeThatIsStillDownAreKept() {
        try (var c = cluster(2, 2, true, 100)) {
            String down = c.replicasOf(KEY, 3).get(0);
            c.link(down).down = true;
            c.at(c.outsideReplicas(KEY, 3)).put(KEY, "v1", null, 0);
            int delivered = c.links.values().stream().mapToInt(l -> l.node.hints().deliver(c.links::get)).sum();
            assertThat(delivered).isZero();
            assertThat(c.links.values().stream().mapToInt(l -> l.node.hints().size()).sum()).isEqualTo(1);
        }
    }

    @Test
    void sloppyQuorumTradesReadConsistencyForWriteAvailability() {
        try (var c = cluster(2, 2, true, 100)) {
            List<String> replicas = c.replicasOf(KEY, 3);
            c.link(replicas.get(0)).down = true;
            c.link(replicas.get(1)).down = true;
            String coordinatorNode = c.outsideReplicas(KEY, 3);

            // Two replicas are down: the write is still accepted (one replica + stand-in hints)...
            var put = c.at(coordinatorNode).put(KEY, "v1", null, 0);
            assertThat(put.replicaAcks()).isEqualTo(1);
            assertThat(put.hintedAcks()).isEqualTo(2);
            // ...but a read cannot find a quorum of the real replicas: the store says so instead of returning a guess.
            assertThatThrownBy(() -> c.at(coordinatorNode).get(KEY)).isInstanceOf(QuorumNotReachedException.class)
                    .hasMessageContaining("1 replicas answered, 2 needed");
        }
    }

    @Test
    void aStrictQuorumRefusesTheWriteInsteadOfAcceptingItSloppily() {
        try (var c = cluster(2, 2, false, 100)) {
            List<String> replicas = c.replicasOf(KEY, 3);
            c.link(replicas.get(0)).down = true;
            c.link(replicas.get(1)).down = true;
            assertThatThrownBy(() -> c.at(c.outsideReplicas(KEY, 3)).put(KEY, "v1", null, 0))
                    .isInstanceOf(QuorumNotReachedException.class).hasMessageContaining("write");
        }
    }

    @Test
    void readQuorumOverlapsWriteQuorumSoAStaleReplicaCannotWin() {
        try (var c = cluster(2, 2, false, 100)) {
            List<String> r = c.replicasOf(KEY, 3);
            String coordinatorNode = c.outsideReplicas(KEY, 3);
            c.link(r.get(0)).down = true;
            c.at(coordinatorNode).put(KEY, "fresh", null, 0);        // acknowledged by r1 and r2 only
            c.link(r.get(0)).down = false;                           // r0 returns (stale: it never saw "fresh")
            c.link(r.get(1)).down = true;                            // and r1 (which has it) goes down
            var read = c.at(coordinatorNode).get(KEY);               // reads r0 (stale) and r2 (fresh)
            assertThat(read.versions()).extracting(Versioned::value).containsExactly("fresh");
            assertThat(read.repaired()).isEqualTo(1);                // r0 was brought up to date by the read
            assertThat(c.link(r.get(0)).node.get(KEY)).extracting(Versioned::value).containsExactly("fresh");
        }
    }

    @Test
    void concurrentWritesBecomeSiblingsAndAMergedWriteResolvesThem() {
        try (var c = cluster(2, 2, true, 100)) {
            c.at("n1").put(KEY, "base", null, 0);
            var context = c.at("n1").get(KEY).context();

            // Two clients update "base" at the same time, through different coordinators, without seeing each other.
            c.at("n2").put(KEY, "from-n2", context, 0);
            c.at("n3").put(KEY, "from-n3", context, 0);

            var conflict = c.at("n4").get(KEY);
            assertThat(conflict.versions()).extracting(Versioned::value).containsExactlyInAnyOrder("from-n2", "from-n3");

            // The client merges them and writes back with the context it was given: the siblings collapse into one version.
            c.at("n4").put(KEY, "merged", conflict.context(), 0);
            var resolved = c.at("n1").get(KEY);
            assertThat(resolved.versions()).extracting(Versioned::value).containsExactly("merged");
        }
    }

    @Test
    void aWriteWithTheLatestContextReplacesNotConflicts() {
        try (var c = cluster(2, 2, true, 100)) {
            c.at("n1").put(KEY, "v1", null, 0);
            c.at("n2").put(KEY, "v2", c.at("n2").get(KEY).context(), 0);
            c.at("n3").put(KEY, "v3", c.at("n3").get(KEY).context(), 0);
            assertThat(c.at("n4").get(KEY).versions()).extracting(Versioned::value).containsExactly("v3");
        }
    }

    @Test
    void whenNoHintFitsTheMissedReplicaIsFixedByTheNextRead() {
        try (var c = cluster(2, 2, false, 0)) {                         // hint capacity 0: nothing is remembered
            List<String> r = c.replicasOf(KEY, 3);
            c.link(r.get(2)).down = true;
            c.at(c.outsideReplicas(KEY, 3)).put(KEY, "v1", null, 0);    // strict quorum: r0 and r1 acknowledge
            c.link(r.get(2)).down = false;
            assertThat(c.link(r.get(2)).node.get(KEY)).isEmpty();
            assertThat(c.at("n1").get(KEY).repaired()).isEqualTo(1);
            assertThat(c.link(r.get(2)).node.get(KEY)).extracting(Versioned::value).containsExactly("v1");
        }
    }

    @Test
    void aDeleteIsATombstoneThatStaleCopiesCannotResurrect() {
        try (var c = cluster(2, 2, false, 100)) {
            List<String> r = c.replicasOf(KEY, 3);
            c.at("n1").put(KEY, "v1", null, 0);
            var ctx = c.at("n1").get(KEY).context();
            c.link(r.get(0)).down = true;                                // r0 keeps the old value while it is away
            c.at(c.outsideReplicas(KEY, 3)).put(KEY, null, ctx, 0);     // delete
            c.link(r.get(0)).down = false;

            var read = c.at("n1").get(KEY);
            assertThat(read.versions()).isEmpty();                       // the tombstone beats the stale "v1"
            assertThat(c.link(r.get(0)).node.get(KEY)).hasSize(1);
            assertThat(c.link(r.get(0)).node.get(KEY).get(0).tombstone()).isTrue();
        }
    }

    @Test
    void valuesExpireAfterTheirTimeToLive() {
        try (var c = cluster(2, 2, true, 100)) {
            c.at("n1").put(KEY, "short-lived", null, 60_000);
            assertThat(c.at("n2").get(KEY).versions()).hasSize(1);
            c.now.addAndGet(59_999);
            assertThat(c.at("n2").get(KEY).versions()).hasSize(1);
            c.now.addAndGet(2);
            assertThat(c.at("n2").get(KEY).versions()).isEmpty();
            assertThat(c.link("n1").node.store().purgeExpired() + c.link("n2").node.store().purgeExpired()
                    + c.link("n3").node.store().purgeExpired() + c.link("n4").node.store().purgeExpired() + c.link("n5").node.store().purgeExpired())
                    .isEqualTo(3);                                       // three replicas dropped it
        }
    }

    @Test
    void theHintStoreIsBounded() {
        HintStore h = new HintStore(2);
        var v = new Versioned("x", VectorClock.EMPTY, 0, 0);
        assertThat(h.add("a", "k1", v)).isTrue();
        assertThat(h.add("a", "k2", v)).isTrue();
        assertThat(h.add("a", "k3", v)).isFalse();
        assertThat(h.size()).isEqualTo(2);
    }
}
