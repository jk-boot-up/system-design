package com.jkbootup.cache.node;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.cache.cluster.ClusterMap;
import com.jkbootup.cache.cluster.NodeInfo;
import com.jkbootup.cache.node.Membership.Address;
import com.jkbootup.cache.node.Membership.Outgoing;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The membership in a world of its own: virtual time, a network that delays, loses and cuts, and processes that crash and come back.
 * One seed is one history, so a failure can be played again exactly.
 */
@Timeout(120)
class MembershipTest {
    private static final class World {
        private record Event(long at, long order, String to, String from, Membership.Message message) {
        }

        final SplittableRandom random;
        final List<Address> voters = new ArrayList<>();
        final Map<String, Membership> nodes = new TreeMap<>();
        final Set<String> cut = new HashSet<>();                // "a>b": messages from a do not reach b
        final Map<Long, ClusterMap> mapOfEpoch = new HashMap<>();
        final PriorityQueue<Event> network = new PriorityQueue<>((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : Long.compare(a.order, b.order));
        long now = 10_000, order;
        double loss = 0;

        World(long seed, int voterCount) {
            random = new SplittableRandom(seed);
            for (int i = 1; i <= voterCount; i++) voters.add(new Address("cache-" + i, "cache-" + i, 7000));
            for (Address v : voters) start(v.id());
        }

        void start(String id) {
            nodes.put(id, new Membership(new NodeInfo(id, id, 7000, now), voters, Membership.Settings.DEFAULT, now, () -> 1000 + now / 1000));
        }

        void send(String from, List<Outgoing> out) {
            for (Outgoing o : out) {
                if (cut.contains(from + ">" + o.to().id()) || random.nextDouble() < loss) continue;
                network.add(new Event(now + 1 + random.nextInt(30), order++, o.to().id(), from, o.message()));
            }
        }

        void run(long millis) {
            for (long end = now + millis; now < end; now += 5) {
                while (!network.isEmpty() && network.peek().at <= now) {
                    Event e = network.poll();
                    Membership m = nodes.get(e.to);
                    if (m != null && !cut.contains(e.from + ">" + e.to)) send(e.to, m.receive(now, e.message));
                    check();
                }
                nodes.forEach((id, m) -> {
                    if ((now / 5 + id.hashCode()) % 4 == 0) send(id, m.tick(now));
                });
                check();
            }
        }

        /** What must be true at every moment of every history. */
        void check() {
            ClusterMap newest = ClusterMap.NONE;
            for (Membership m : nodes.values()) {
                ClusterMap known = mapOfEpoch.putIfAbsent(m.map().epoch(), m.map());
                assertThat(known == null || known.equals(m.map())).as("one map per epoch: %s and %s", known, m.map()).isTrue();
                if (m.map().epoch() > newest.epoch()) newest = m.map();
            }
            for (Membership m : nodes.values())
                if (m.serving(now)) assertThat(newest.contains(m.self())).as("%s serves but was removed by %s", m.self(), newest).isTrue();
        }

        void isolate(String id) {
            for (String other : nodes.keySet()) {
                cut.add(id + ">" + other);
                cut.add(other + ">" + id);
            }
        }

        List<String> members(String asSeenBy) {
            return nodes.get(asSeenBy).map().nodes().stream().map(NodeInfo::id).toList();
        }

        void assertAllAgreeOnEverybody() {
            for (Membership m : nodes.values()) {
                assertThat(members(m.self().id())).containsExactlyElementsOf(nodes.keySet());
                assertThat(m.map()).isEqualTo(nodes.values().iterator().next().map());
                assertThat(m.serving(now)).isTrue();
            }
        }
    }

    @Test
    void threeNodesFindEachOther() {
        World w = new World(1, 3);
        w.run(4000);
        w.assertAllAgreeOnEverybody();
    }

    @Test
    void aDeadNodeIsRemovedInAboutOneAndAHalfSeconds() {
        World w = new World(2, 3);
        w.run(4000);
        w.nodes.remove("cache-1");
        long start = w.now;
        while (w.members("cache-2").contains("cache-1") && w.now < start + 10_000) w.run(5);
        assertThat(w.now - start).isBetween(900L, 1700L);
    }

    @Test
    void aNodeThatIsCutOffFallsSilentBeforeTheOthersReplaceIt() {
        World w = new World(3, 3);
        w.run(4000);
        w.isolate("cache-2");
        long start = w.now, silentAfter = 0, replacedAfter = 0;
        while (replacedAfter == 0) {
            w.run(5);
            if (silentAfter == 0 && !w.nodes.get("cache-2").serving(w.now)) silentAfter = w.now - start;
            if (!w.members("cache-1").contains("cache-2")) replacedAfter = w.now - start;
        }
        assertThat(silentAfter).isPositive().isLessThan(replacedAfter);
        w.cut.clear();
        w.run(3000);
        w.assertAllAgreeOnEverybody();
    }

    @Test
    void withoutAMajorityNothingChangesAndNobodyAnswers() {
        World w = new World(4, 3);
        w.run(4000);
        w.nodes.remove("cache-2");
        w.nodes.remove("cache-3");
        ClusterMap before = w.nodes.get("cache-1").map();
        w.run(10_000);
        assertThat(w.nodes.get("cache-1").map()).isEqualTo(before);
        assertThat(w.nodes.get("cache-1").serving(w.now)).isFalse();
    }

    @Test
    void aLinkThatFailsBetweenTwoNodesOnlyRemovesNobody() {
        World w = new World(5, 3);
        w.run(4000);
        w.cut.add("cache-1>cache-3");
        w.cut.add("cache-3>cache-1");
        w.run(10_000);
        assertThat(w.members("cache-2")).containsExactly("cache-1", "cache-2", "cache-3");
        assertThat(w.nodes.values()).allMatch(m -> m.serving(w.now));      // each still hears two of three voters, itself included
    }

    @Test
    void aNodeThatIsNoVoterJoinsAndIsRemovedLikeTheOthers() {
        World w = new World(6, 3);
        w.run(4000);
        w.start("cache-4");
        w.run(2000);
        w.assertAllAgreeOnEverybody();
        w.nodes.remove("cache-4");
        w.run(3000);
        assertThat(w.members("cache-1")).doesNotContain("cache-4");
    }

    @Test
    void aQuickRestartIsNoticedByItsNewIncarnation() {
        World w = new World(7, 3);
        w.run(4000);
        NodeInfo before = w.nodes.get("cache-3").self();
        w.start("cache-3");                    // shorter than any timeout: nobody ever suspected it
        w.run(1500);
        ClusterMap map = w.nodes.get("cache-1").map();
        assertThat(map.contains(before)).isFalse();
        assertThat(map.byId("cache-3").orElseThrow().incarnation()).isGreaterThan(before.incarnation());
        w.run(1500);
        w.assertAllAgreeOnEverybody();
    }

    @Test
    void whoLeavesInOrderIsRemovedWithoutWaiting() {
        World w = new World(8, 3);
        w.run(4000);
        long start = w.now;
        w.send("cache-3", w.nodes.get("cache-3").leave(w.now));
        while (w.members("cache-1").contains("cache-3")) w.run(5);
        assertThat(w.now - start).isLessThan(300);
    }

    @Test
    void afterARestartOfEverybodyEpochsStillGrow() {
        World w = new World(9, 3);
        w.run(4000);
        long before = w.nodes.get("cache-1").map().epoch();
        for (String id : List.copyOf(w.nodes.keySet())) w.start(id);
        w.network.clear();
        w.run(4000);
        w.assertAllAgreeOnEverybody();
        assertThat(w.nodes.get("cache-1").map().epoch()).isGreaterThan(before);
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 5})
    void randomHistoriesNeverBreakTheRulesAndAlwaysHeal(int voters) {
        for (int seed = 0; seed < 60; seed++) {
            World w = new World(1000 + seed, voters);
            w.start("cache-8");
            w.run(3000);
            w.loss = 0.05;
            Set<String> down = new HashSet<>();
            for (int i = 0; i < 12; i++) {
                List<String> ids = List.copyOf(w.nodes.keySet());
                String some = ids.get(w.random.nextInt(ids.size()));
                switch (w.random.nextInt(5)) {
                    case 0 -> w.isolate(some);
                    case 1 -> w.cut.add(some + ">" + ids.get(w.random.nextInt(ids.size())));      // one direction only
                    case 2 -> w.cut.clear();
                    case 3 -> {
                        if (down.size() < voters / 2) {
                            down.add(some);
                            w.nodes.remove(some);
                        }
                    }
                    default -> {
                        for (String id : down) w.start(id);
                        down.clear();
                    }
                }
                w.run(200 + w.random.nextInt(2500));
            }
            w.cut.clear();
            w.loss = 0;
            for (String id : down) w.start(id);
            w.run(8000);
            w.assertAllAgreeOnEverybody();
        }
    }
}
