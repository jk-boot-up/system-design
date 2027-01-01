package com.jkbootup.queue.cluster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.queue.cluster.ClusterView.Node;
import com.jkbootup.queue.cluster.ClusterView.PartitionState;
import com.jkbootup.queue.log.LogConfig;
import com.jkbootup.queue.log.ManualClock;
import com.jkbootup.queue.net.In;
import com.jkbootup.queue.net.Out;
import com.jkbootup.queue.net.QueueException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ControllerStateTest {
    private static final long SESSION = 3000;
    private final List<ControllerState.Change> journal = new ArrayList<>();
    private final ControllerState state = new ControllerState(SESSION, c -> { journal.add(c); return journal.size() - 1; });

    private static Node node(int id, long incarnation) { return new Node(id, incarnation, "h" + id, 1, "x" + id, 2, "zone-" + id % 3, true); }

    private void start(int brokers, int partitions, int rf) {
        for (int i = 1; i <= brokers; i++) state.heartbeat(node(i, 1), 0);
        state.createTopic(new TopicRequest("t", partitions, rf, Math.max(1, rf - 1), LogConfig.DEFAULT));
    }

    private PartitionState p(int i) { return state.view().partition("t", i).orElseThrow(); }

    private void beat(long now, int... ids) {
        for (int id : ids) state.heartbeat(node(id, 1), now);
        state.tick(now);
    }

    @Test
    void theNextInSyncReplicaLeadsWhenTheLeaderFallsSilent() {
        start(3, 1, 3);
        var before = p(0);
        int a = before.leader(), b = before.replicas().get(1), c = before.replicas().get(2);
        beat(SESSION, b, c);
        assertEquals(a, p(0).leader(), "silent for exactly one session is not yet dead");
        beat(SESSION + 1, b, c);
        assertEquals(b, p(0).leader());
        assertEquals(before.leaderEpoch() + 1, p(0).leaderEpoch());
        assertEquals(List.of(b, c), p(0).inSync());
    }

    @Test
    void aReplicaThatIsNotInSyncNeverLeads() {
        start(3, 1, 3);
        int a = p(0).leader(), b = p(0).replicas().get(1), c = p(0).replicas().get(2);
        state.alterInSync("t", 0, a, 1, 1, List.of(a), Map.of());
        beat(SESSION + 1, b, c);
        assertEquals(-1, p(0).leader(), "b and c are alive but may miss committed messages");
        assertEquals(List.of(a), p(0).inSync());
        state.heartbeat(node(a, 2), SESSION + 2);
        assertEquals(a, p(0).leader(), "the one that has everything is back");
    }

    @Test
    void aQuickRestartCountsAsADeath() {
        start(3, 1, 3);
        int a = p(0).leader();
        state.heartbeat(node(a, 2), 10);
        assertFalse(p(0).inSync().contains(a), "it may have lost what was only in memory");
        assertTrue(p(0).leader() != a);
    }

    @Test
    void onlyTheLeaderOfTheCurrentEpochChangesTheInSyncSet() {
        start(3, 1, 3);
        int a = p(0).leader(), b = p(0).replicas().get(1), c = p(0).replicas().get(2);
        assertEquals(p(0), state.alterInSync("t", 0, b, 1, 1, List.of(b), Map.of()), "not the leader");
        assertEquals(p(0), state.alterInSync("t", 0, a, 0, 1, List.of(a), Map.of()), "an old epoch");
        assertEquals(List.of(a, b), state.alterInSync("t", 0, a, 1, 1, List.of(a, b), Map.of()).inSync());
        assertEquals(List.of(a, b), state.alterInSync("t", 0, a, 1, 1, List.of(a), Map.of()).inSync(), "decided on an old version");
        assertEquals(List.of(a, b), state.alterInSync("t", 0, a, 1, 2, List.of(a, b, c), Map.of(c, 99L)).inSync(), "c has restarted since it was seen");
        assertEquals(List.of(a, b, c), state.alterInSync("t", 0, a, 1, 2, List.of(a, b, c), Map.of(c, 1L)).inSync());
    }

    @Test
    void aBrokerThatSaysGoodbyeIsReplacedAtOnce() {
        start(3, 1, 3);
        int a = p(0).leader();
        state.leave(a, 99);
        assertEquals(a, p(0).leader(), "a late goodbye of an earlier process");
        state.leave(a, 1);
        assertTrue(p(0).leader() != a);
    }

    @Test
    void leadershipGoesBackToTheFirstReplicaWhenItIsInSyncAgain() {
        start(3, 1, 3);
        int a = p(0).leader();
        state.leave(a, 1);
        state.heartbeat(node(a, 2), 100);
        assertEquals(0, state.preferFirstReplicas(100_000, 5000), "alive but not in sync");
        int leader = p(0).leader();
        var all = p(0).replicas();
        state.alterInSync("t", 0, leader, p(0).leaderEpoch(), p(0).version(), all, Map.of(a, 2L, all.get(1), 1L, all.get(2), 1L));
        assertEquals(0, state.preferFirstReplicas(1000, 5000), "not up for long enough");
        assertEquals(1, state.preferFirstReplicas(6000, 5000));
        assertEquals(a, p(0).leader());
    }

    @Test
    void topicsAreCheckedAndNotCreatedTwice() {
        start(3, 1, 3);
        assertThrows(QueueException.class, () -> state.createTopic(new TopicRequest("t", 1, 1, 1, LogConfig.DEFAULT)));
        assertThrows(QueueException.class, () -> state.createTopic(new TopicRequest("four", 1, 4, 1, LogConfig.DEFAULT)));
        for (String bad : List.of("", "..", "a/b", "../../etc", "x".repeat(101)))
            assertThrows(QueueException.class, () -> new TopicRequest(bad, 1, 1, 1, LogConfig.DEFAULT).checked(), bad);
        assertThrows(QueueException.class, () -> new TopicRequest("t2", 1, 2, 3, LogConfig.DEFAULT).checked());
    }

    /**
     * Whatever happens to the brokers: a leader is alive and in sync, the set is never empty, epochs never go back, a leader change always has a new
     * epoch, and the set only loses its last member never.
     */
    @Test
    void theSafetyRulesHoldForRandomHistories() {
        for (int seed = 0; seed < 60; seed++) {
            var random = new Random(seed);
            var log = new ArrayList<ControllerState.Change>();
            var s = new ControllerState(SESSION, c -> { log.add(c); return log.size() - 1; });
            Map<Integer, Long> incarnation = new HashMap<>();
            var up = new HashSet<Integer>();
            for (int i = 1; i <= 5; i++) {
                incarnation.put(i, 1L);
                up.add(i);
                s.heartbeat(node(i, 1), 0);
            }
            s.createTopic(new TopicRequest("t", 6, 3, 2, LogConfig.DEFAULT));
            long now = 0;
            for (int step = 0; step < 300; step++) {
                now += random.nextInt(900);
                int id = 1 + random.nextInt(5);
                var before = s.view();
                switch (random.nextInt(5)) {
                    case 0 -> up.remove(id);
                    case 1 -> { if (up.add(id)) incarnation.merge(id, 1L, Long::sum); }
                    case 2 -> {
                        var p = before.partition("t", random.nextInt(6)).orElseThrow();
                        if (p.leader() >= 0) {
                            var wanted = p.replicas().stream().filter(r -> r == p.leader() || random.nextBoolean()).toList();
                            s.alterInSync("t", p.index(), p.leader(), p.leaderEpoch() - (random.nextInt(4) == 0 ? 1 : 0), p.version(), wanted, incarnation);
                        }
                    }
                    case 3 -> s.preferFirstReplicas(now, 2000);
                    default -> { }
                }
                for (int b : up) s.heartbeat(node(b, incarnation.get(b)), now);
                s.tick(now);
                var after = s.view();
                for (int i = 0; i < 6; i++) {
                    var o = before.partition("t", i).orElseThrow();
                    var p = after.partition("t", i).orElseThrow();
                    assertFalse(p.inSync().isEmpty());
                    assertTrue(p.replicas().containsAll(p.inSync()));
                    assertTrue(p.leaderEpoch() >= o.leaderEpoch() && p.version() >= o.version());
                    if (p.leader() >= 0) assertTrue(p.inSync().contains(p.leader()) && after.node(p.leader()).orElseThrow().alive());
                    if (p.leader() != o.leader()) assertTrue(p.leaderEpoch() > o.leaderEpoch());
                }
            }
            var replayed = new ControllerState(SESSION, c -> 0);
            for (int i = 0; i < log.size(); i++) replayed.replay(log.get(i), i, now);
            assertEquals(s.view(), replayed.view(), "the journal rebuilds the same state");
        }
    }

    @Test
    void theJournalSurvivesCompactionAndItsVersionNeverGoesBack(@TempDir Path dir) {
        var clock = new ManualClock();
        ClusterView before;
        try (var j = new MetadataJournal(dir, clock)) {
            var s = new ControllerState(SESSION, j::append);
            for (int i = 1; i <= 3; i++) s.heartbeat(node(i, 1), 0);
            s.createTopic(new TopicRequest("t", 3, 3, 2, LogConfig.DEFAULT));
            for (int i = 2; i < 12_000; i++) s.heartbeat(node(1 + i % 3, i), i);       // enough to fill several segments
            before = s.view();
        }
        try (var j = new MetadataJournal(dir, clock)) {
            var s = new ControllerState(SESSION, j::append);
            var count = new int[1];
            j.replay((c, place) -> { s.replay(c, place, 0); count[0]++; });
            assertEquals(before, s.view());
            assertTrue(count[0] < before.version() / 2, count[0] + " records are left of " + before.version());
        }
    }

    @Test
    void replicasAreSpreadOverZonesAndBrokers() {
        var brokers = new ArrayList<Placement.Candidate>();
        for (int i = 0; i < 6; i++) brokers.add(new Placement.Candidate(i, "z" + i / 2));
        var placed = Placement.assign(brokers, 60, 3, 0);
        var leads = new HashMap<Integer, Integer>();
        var holds = new HashMap<Integer, Integer>();
        for (var r : placed) {
            assertEquals(3, new HashSet<>(r).size());
            assertEquals(3, r.stream().map(id -> id / 2).distinct().count(), "one replica per zone: " + r);
            leads.merge(r.getFirst(), 1, Integer::sum);
            r.forEach(id -> holds.merge(id, 1, Integer::sum));
        }
        assertTrue(leads.values().stream().allMatch(n -> n == 10), leads.toString());
        assertTrue(holds.values().stream().allMatch(n -> n >= 24 && n <= 36), holds.toString());
        assertThrows(IllegalArgumentException.class, () -> Placement.assign(brokers.subList(0, 2), 1, 3, 0));
    }

    @Test
    void aViewSurvivesTheWire() {
        start(3, 4, 3);
        var out = new Out();
        state.view().write(out);
        assertEquals(state.view(), ClusterView.read(new In(out.done())));
    }
}
