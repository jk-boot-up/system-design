package com.jkbootup.locks.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.locks.table.Command;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Five nodes and six clients live through a minute of crashes, cuts, frozen clients, lost, late and repeated messages, once per seed. The rules are checked after
 * every event; then the network heals and the cluster must work again.
 */
class RandomHistoriesTest {
    private static final long SEEDS = Long.getLong("seeds", 150);

    record Outcome(long delivered, long committed, int granted, int lost, int crashes, long term) { }

    @Test
    void noHistoryBreaksARule() {
        long delivered = 0, committed = 0, granted = 0, lost = 0, crashes = 0, terms = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            try {
                Outcome o = live(seed, true, 60_000);
                delivered += o.delivered;
                committed += o.committed;
                granted += o.granted;
                lost += o.lost;
                crashes += o.crashes;
                terms += o.term;
            } catch (AssertionError | RuntimeException e) {
                throw new AssertionError("seed " + seed + ": " + e.getMessage(), e);
            }
        }
        System.out.printf("simulator: %d seeds, %d messages, %d entries committed, %d locks granted, %d sessions lost, %d crashes, %d terms%n",
                SEEDS, delivered, committed, granted, lost, crashes, terms);
        assertTrue(granted > SEEDS * 20, "the histories must do real work");
        assertTrue(lost > 0, "some sessions must end, or expiry is not tested");
    }

    /** Shows that the checks can fail. A disk that says "written" too early is the most common way to break Raft in real life. */
    @Test
    void aDiskThatLiesAboutSyncIsCaught() {
        int caught = 0;
        String example = "";
        for (long seed = 1; seed <= 40; seed++) {
            try {
                live(seed, false, 60_000);
            } catch (AssertionError | IllegalStateException e) {
                caught++;
                example = "seed " + seed + ": " + e.getMessage();
            }
        }
        System.out.println("lying disks: caught in " + caught + " of 40 histories, for example " + example);
        assertTrue(caught > 0, "forty histories with lying disks and no rule was broken: the checks see nothing");
    }

    @Test
    void theSameSeedGivesTheSameHistory() {
        assertEquals(live(7, true, 30_000), live(7, true, 30_000));
    }

    static Outcome live(long seed, boolean honest, long ms) {
        SimCluster c = new SimCluster(seed, 5, honest, 60);
        Map<String, SimClient> believers = SimClient.newBelievers();
        Map<String, Long> tokens = new HashMap<>();
        List<SimClient> clients = new ArrayList<>();
        for (int i = 0; i < 6; i++) clients.add(new SimClient(c, "client" + i, new String[] {"a", "b"}, believers, tokens));
        clients.forEach(SimClient::start);
        int[] crashes = {0};
        trouble(c, ms, crashes);
        freezes(c, clients, ms);
        c.runUntil(ms);

        // Peace: everything must heal by itself.
        c.heal();
        for (int id : List.copyOf(c.nodes.keySet())) c.start(id);
        SimCluster.Node leader = c.awaitLeader();
        boolean[] ok = {false};
        leader.run(() -> leader.server.submit(c.now, new Command.OpenSession("after-the-storm", "sim", "last", 60_000), r -> ok[0] = true));
        c.runFor(5_000);
        assertTrue(ok[0], "a healed cluster must accept commands");
        long applied = c.leader().server.raft().appliedIndex();
        c.runFor(1_000);
        for (SimCluster.Node n : c.nodes.values()) {
            assertTrue(n.server.raft().appliedIndex() >= applied, "node " + n.id + " did not catch up: " + n.server.raft().appliedIndex() + " of " + applied);
        }
        return new Outcome(c.delivered, c.committed.lastKey(), clients.stream().mapToInt(x -> x.granted).sum(), clients.stream().mapToInt(x -> x.lost).sum(),
                crashes[0], c.leader().server.raft().term());
    }

    private static void freezes(SimCluster c, List<SimClient> clients, long until) {
        c.after(1_000 + c.random.nextInt(6_000), () -> {
            if (c.now >= until) return;
            clients.get(c.random.nextInt(clients.size())).freeze(500 + c.random.nextInt(5_000));
            freezes(c, clients, until);
        });
    }

    private static void trouble(SimCluster c, long until, int[] crashes) {
        c.after(500 + c.random.nextInt(4_000), () -> {
            if (c.now >= until) return;
            int id = 1 + c.random.nextInt(5);
            SimCluster.Node leader = c.leader();
            switch (c.random.nextInt(8)) {
                case 0, 1 -> {
                    int victim = leader != null && c.random.nextBoolean() ? leader.id : id;
                    c.crash(victim);
                    crashes[0]++;
                    c.after(200 + c.random.nextInt(6_000), () -> c.start(victim));
                }
                case 2 -> c.isolate(leader != null ? leader.id : id);
                case 3 -> c.split(Set.of(id, 1 + id % 5));
                case 4 -> c.cut.add(id + ">" + (1 + id % 5));                     // one direction only
                case 5 -> {
                    c.loss = c.random.nextDouble() * 0.3;
                    c.repeat = c.random.nextDouble() * 0.3;
                    c.maxDelay = 5 + c.random.nextInt(150);
                }
                case 6 -> {                                                        // the whole room loses power
                    for (int n : List.copyOf(c.nodes.keySet())) {
                        c.crash(n);
                        crashes[0]++;
                        c.after(100 + c.random.nextInt(1_500), () -> c.start(n));
                    }
                }
                default -> {
                    c.heal();
                    c.maxDelay = 10;
                }
            }
            trouble(c, until, crashes);
        });
    }
}
