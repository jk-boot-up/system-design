package com.jkbootup.queue.group;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.record.TopicPartition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ConsumerGroupTest {
    private static final long SESSION = 6000;
    private static final Set<String> T = Set.of("t");
    private final ConsumerGroup group = new ConsumerGroup(SESSION, 0, 0);

    private static List<TopicPartition> partitions(int n) { return IntStream.range(0, n).mapToObj(i -> new TopicPartition("t", i)).toList(); }

    private Set<TopicPartition> beat(String m, boolean joining, Set<TopicPartition> holding, int n, long now) {
        return Set.copyOf(group.heartbeat(m, joining, T, holding, partitions(n), now).assigned());
    }

    @Test
    void theFirstMemberGetsEverythingAtOnce() {
        assertEquals(6, beat("a", true, Set.of(), 6, 0).size());
    }

    @Test
    void aPartitionMovesOnlyAfterItsReaderHasLetGo() {
        var a = beat("a", true, Set.of(), 4, 0);
        assertEquals(Set.of(), beat("b", true, Set.of(), 4, 1), "everything still belongs to a");
        var keep = beat("a", false, a, 4, 2);
        assertEquals(2, keep.size(), "a is asked to give two back");
        assertEquals(Set.of(), beat("b", false, Set.of(), 4, 3), "but it has not said that it stopped");
        beat("a", false, keep, 4, 4);
        var b = beat("b", false, Set.of(), 4, 5);
        assertEquals(2, b.size());
        assertTrue(java.util.Collections.disjoint(keep, b));
        assertTrue(a.containsAll(keep), "a kept what it already read");
    }

    @Test
    void aSilentMemberLosesItsPartitionsAfterOneSession() {
        beat("a", true, Set.of(), 4, 0);
        assertEquals(0, beat("b", true, Set.of(), 4, SESSION).size());
        assertEquals(4, beat("b", false, Set.of(), 4, SESSION + 1).size());
        assertEquals(ErrorCode.UNKNOWN_MEMBER, assertThrows(QueueException.class, () -> beat("a", false, Set.of(), 4, SESSION + 2)).code);
    }

    @Test
    void aMemberThatLeavesIsReplacedAtOnce() {
        beat("a", true, Set.of(), 4, 0);
        beat("b", true, Set.of(), 4, 1);
        group.leave("a");
        assertEquals(4, beat("b", false, Set.of(), 4, 2).size());
    }

    @Test
    void onlyTheOwnerMaySaveAPosition() {
        var a = beat("a", true, Set.of(), 2, 0);
        beat("b", true, Set.of(), 2, 1);
        var keep = beat("a", false, a, 2, 2);
        group.checkOwner("a", a, 3);                        // still the owner until it lets go: this is its chance to save
        beat("a", false, keep, 2, 4);
        beat("b", false, Set.of(), 2, 5);
        assertEquals(ErrorCode.NOT_OWNER, assertThrows(QueueException.class, () -> group.checkOwner("a", a, 6)).code);
        assertEquals(ErrorCode.UNKNOWN_MEMBER, assertThrows(QueueException.class, () -> group.checkOwner("ghost", a, 6)).code);
    }

    @Test
    void moreMembersThanPartitionsLeavesSomeIdle() {
        for (String m : List.of("a", "b", "c")) beat(m, true, Set.of(), 2, 0);
        var held = new HashMap<String, Set<TopicPartition>>();
        for (int round = 0; round < 6; round++) for (String m : List.of("a", "b", "c")) held.put(m, beat(m, false, held.getOrDefault(m, Set.of()), 2, round));
        assertEquals(List.of(0, 1, 1), held.values().stream().map(Set::size).sorted().toList());
    }

    @Test
    void aNewCoordinatorWaitsOneSessionBeforeItGrantsAnything() {
        var fresh = new ConsumerGroup(SESSION, 100 + SESSION, 5L << 32);
        assertEquals(0, fresh.heartbeat("a", true, T, Set.of(), partitions(3), 100).assigned().size());
        assertEquals(0, fresh.heartbeat("a", false, T, Set.of(), partitions(3), 100 + SESSION - 1).assigned().size());
        var grant = fresh.heartbeat("a", false, T, Set.of(), partitions(3), 100 + SESSION);
        assertEquals(3, grant.assigned().size());
        assertTrue(grant.generation() > (4L << 32 | 0xFFFFFFFFL), "newer than everything the coordinator of epoch 4 has said");
    }

    @Test
    void fewPartitionsMoveWhenOneMemberJoinsOrLeaves() {
        Map<String, Set<String>> members = new HashMap<>();
        for (int i = 0; i < 5; i++) members.put("m" + i, T);
        var before = StickyAssignor.assign(members, partitions(30), Map.of());
        assertTrue(before.values().stream().allMatch(s -> s.size() == 6));
        members.put("new", T);
        var after = StickyAssignor.assign(members, partitions(30), before);
        assertTrue(after.values().stream().allMatch(s -> s.size() == 5));
        long moved = before.entrySet().stream().mapToLong(e -> e.getValue().stream().filter(p -> !after.get(e.getKey()).contains(p)).count()).sum();
        assertEquals(5, moved, "exactly the share of the new member");
    }

    @Test
    void membersGetOnlyTopicsTheyAskedFor() {
        var all = new ArrayList<>(partitions(4));
        for (int i = 0; i < 4; i++) all.add(new TopicPartition("u", i));
        var shares = StickyAssignor.assign(Map.of("both", Set.of("t", "u"), "only-u", Set.of("u")), all, Map.of());
        assertTrue(shares.get("only-u").stream().allMatch(p -> p.topic().equals("u")));
        assertEquals(8, StickyAssignor.union(shares.values()).size());
        assertEquals(4, shares.get("only-u").size());
    }

    /**
     * Members that join, leave, crash, pause and lose answers, seen from their side: what each believes it may read. No partition is ever believed
     * to belong to two living members, and after the storm the shares are even.
     */
    @Test
    void noPartitionEverHasTwoReaders() {
        final class Client {
            final String id;
            Set<TopicPartition> holding = new HashSet<>(), granted = Set.of();
            boolean joined;
            long confirmed;

            Client(String id, long now) { this.id = id; this.confirmed = now; }
        }
        for (int seed = 0; seed < 40; seed++) {
            var random = new Random(seed);
            var g = new ConsumerGroup(SESSION, 0, 0);
            var clients = new ArrayList<Client>();
            long now = 0;
            int names = 0, n = 7;
            for (int step = 0; step < 1500; step++) {
                now += random.nextInt(400);
                boolean calm = step > 1300;
                if (!calm && clients.size() < 5 && random.nextInt(20) == 0) clients.add(new Client("c" + names++, now));
                if (clients.isEmpty()) continue;
                Client c = clients.get(random.nextInt(clients.size()));
                if (now - c.confirmed > SESSION) {          // stops by itself
                    clients.remove(c);
                    if (calm) clients.add(new Client("c" + names++, now));
                    continue;
                }
                switch (calm ? random.nextInt(6) : random.nextInt(10)) {
                    case 0, 1, 2 -> {                       // the application gets around to letting go
                        c.holding.removeIf(p -> !c.granted.contains(p));
                    }
                    case 9 -> {
                        if (random.nextInt(6) == 0) {
                            clients.remove(c);
                            if (random.nextBoolean()) g.leave(c.id);
                        }
                    }
                    default -> {
                        try {
                            var got = g.heartbeat(c.id, !c.joined, T, Set.copyOf(c.holding), partitions(n), now).assigned();
                            if (!calm && random.nextInt(5) == 0) break;                 // the answer is lost
                            c.joined = true;
                            c.confirmed = now;
                            c.granted = Set.copyOf(got);
                            c.holding.addAll(got);
                        } catch (QueueException e) {
                            clients.remove(c);
                        }
                    }
                }
                var readers = new HashMap<TopicPartition, String>();
                for (Client x : clients) if (now - x.confirmed <= SESSION) for (TopicPartition p : x.holding) {
                    String other = readers.put(p, x.id);
                    assertEquals(null, other, "seed " + seed + " step " + step + ": " + p + " is read by " + x.id + " and " + other);
                }
            }
            for (int round = 0; round < 5; round++) for (Client c : clients) {
                try {
                    var got = Set.copyOf(g.heartbeat(c.id, !c.joined, T, c.holding, partitions(n), now).assigned());
                    c.joined = true;
                    c.holding = new HashSet<>(got);
                } catch (QueueException e) {
                    c.joined = false;
                    c.holding = new HashSet<>();
                }
            }
            if (!clients.isEmpty() && g.describe().members().size() == clients.size()) {
                assertEquals(n, clients.stream().mapToInt(c -> c.holding.size()).sum(), "seed " + seed);
                int most = clients.stream().mapToInt(c -> c.holding.size()).max().orElse(0), least = clients.stream().mapToInt(c -> c.holding.size()).min().orElse(0);
                assertTrue(most - least <= 1, "seed " + seed + ": " + most + " and " + least);
            }
        }
    }
}
