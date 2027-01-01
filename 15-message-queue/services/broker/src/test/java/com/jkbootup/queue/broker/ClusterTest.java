package com.jkbootup.queue.broker;

import static com.jkbootup.queue.broker.TestCluster.CLIENT;
import static com.jkbootup.queue.broker.TestCluster.until;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.queue.cli.Trial;
import com.jkbootup.queue.client.ClusterClient;
import com.jkbootup.queue.client.Consumer;
import com.jkbootup.queue.client.Producer;
import com.jkbootup.queue.log.LogConfig;
import com.jkbootup.queue.net.Api;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.Out;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.record.BatchBuilder;
import com.jkbootup.queue.record.Compression;
import com.jkbootup.queue.record.TopicPartition;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Three brokers and a controller with real sockets and files; brokers die in the middle of the work. */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class ClusterTest {
    @TempDir Path dir;

    private static byte[] b(String s) { return s.getBytes(); }

    private static List<String> texts(List<Consumer.Received> got) { return got.stream().map(m -> m.message().valueText()).toList(); }

    @Test
    void messagesArriveInOrderPerKeyWithAndWithoutCompression() throws IOException {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 4, 3, 2);
            for (var compression : Compression.values()) try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT.withCompression(compression))) {
                for (int i = 0; i < 2000; i++) p.send("t", b("k" + i % 20), b(compression + " " + i));
            }
            var got = Trial.readAll(c.addresses(), CLIENT, "t");
            assertEquals(4000, got.size());
            Map<String, Integer> last = new HashMap<>();
            for (var m : got) if (m.message().valueText().startsWith("NONE")) {
                int n = Integer.parseInt(m.message().valueText().split(" ")[1]);
                assertTrue(last.getOrDefault(m.message().keyText(), -1) < n);
                last.put(m.message().keyText(), n);
            }
        }
    }

    @Test
    void whatWasConfirmedSurvivesTheDeathOfTheLeader() throws IOException {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 1, 3, 2);
            int leader = c.leader("t", 0);
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT)) {
                for (int i = 0; i < 100; i++) p.send("t", null, b("before " + i));
                p.flush();
                c.kill(leader);
                for (int i = 0; i < 100; i++) p.send("t", null, b("after " + i));
                p.flush();
                assertTrue(p.retries() > 0);
            }
            assertTrue(c.leader("t", 0) != leader);
            var got = texts(Trial.readAll(c.addresses(), CLIENT, "t"));
            assertEquals(200, got.size());
            assertEquals("before 0", got.getFirst());
            assertEquals("after 99", got.getLast());
        }
    }

    /** Clients still hold the old addresses for a moment, and keep their connections. Whoever reaches the wrong broker must not stay with it. */
    @Test
    void twoBrokersThatComeBackWithEachOthersAddressAreFoundAgain() throws Exception {
        try (var c = new TestCluster(dir, 3); var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT)) {
            c.topic("t", 6, 3, 2);
            var stop = new java.util.concurrent.atomic.AtomicBoolean();
            var failed = new java.util.concurrent.atomic.AtomicInteger();
            var sending = Thread.ofPlatform().start(() -> {
                for (int i = 0; !stop.get(); i++) {
                    p.send("t", b("k" + i), b("v" + i)).whenComplete((at, e) -> { if (e != null) failed.incrementAndGet(); });
                    java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
                }
            });
            Thread.sleep(500);
            c.exchange(2, 3);
            try {
                until("all replicas in sync", () -> List.of(0, 1, 2, 3, 4, 5).stream().allMatch(i -> c.state("t", i).inSync().size() == 3));
                c.kill(1);                                  // so that the two others must lead
                until("broker 2 leads again", () -> List.of(0, 1, 2, 3, 4, 5).stream().allMatch(i -> c.leader("t", i) > 1)
                        && List.of(0, 1, 2, 3, 4, 5).stream().anyMatch(i -> c.leader("t", i) == 2));
            } finally {
                stop.set(true);
                sending.join();
            }
            // A message for each partition, so also for those of broker 2. With a connection to the wrong broker these would be refused until the time is over.
            long from = System.nanoTime();
            for (int i = 0; i < 100; i++) p.send("t", b("last" + i), b("v")).get(10, TimeUnit.SECONDS);
            assertTrue(System.nanoTime() - from < 5_000_000_000L, "took " + (System.nanoTime() - from) / 1_000_000 + " ms");
            assertEquals(0, failed.get());
        }
    }

    /** The main promise, under random crashes: every confirmed message is there exactly once and in order. */
    @Test
    void nothingIsLostOrDoubledWhileBrokersDieAndComeBack() throws Exception {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 3, 3, 2);
            var random = new Random(11);
            var trial = CompletableFuture.supplyAsync(() -> {
                try {
                    return Trial.run(c.addresses(), CLIENT, "t", 12_000, 20, 1500, Producer.Options.DEFAULT);
                } catch (InterruptedException e) {
                    throw new CompletionException(e);
                }
            }, r -> Thread.ofPlatform().start(r));
            int kills = 0;
            while (!trial.isDone() && kills < 5) {
                Thread.sleep(700);
                int victim = 1 + random.nextInt(3);
                c.kill(victim);
                kills++;
                Thread.sleep(500 + random.nextInt(1000));
                c.start(victim);
                until("all replicas in sync", () -> List.of(0, 1, 2).stream().allMatch(i -> c.state("t", i).inSync().size() == 3));
            }
            var result = trial.join();
            System.out.println("after " + kills + " kills: " + result);
            assertTrue(result.confirmed() > 5000, result.toString());
            assertEquals(0, result.failed());
            assertEquals(0, result.lost());
            assertEquals(0, result.repeated());
            assertEquals(0, result.disordered());
        }
    }

    @Test
    void aPartitionWaitsForItsLastInSyncReplicaInsteadOfForgettingMessages() throws Exception {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 1, 3, 2);
            int leader = c.leader("t", 0);
            // The followers die, the leader goes on alone, then it dies too, and a follower that misses the message comes back first.
            for (int id : List.of(1, 2, 3)) if (id != leader) c.kill(id);
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT.withAcks(1))) {
                p.send("t", null, b("only the leader has this")).get(5, TimeUnit.SECONDS);
            }
            until("the leader is alone", () -> c.state("t", 0).inSync().equals(List.of(leader)));
            c.kill(leader);
            int other = leader % 3 + 1;
            c.start(other);
            Thread.sleep(1500);
            assertEquals(-1, c.leader("t", 0), "available again would mean forgetting the message; the partition waits instead");
            c.start(leader);
            until("the old leader is back", () -> c.leader("t", 0) == leader);
            // Readers see it as soon as a second copy exists, because the topic asks for two.
            until("the message is committed", () -> !Trial.readAll(c.addresses(), CLIENT, "t").isEmpty());
            assertEquals(List.of("only the leader has this"), texts(Trial.readAll(c.addresses(), CLIENT, "t")));
        }
    }

    @Test
    void aRetriedBatchIsStoredOnceAlsoByTheNextLeader() throws Exception {
        try (var c = new TestCluster(dir, 3); var client = new ClusterClient(c.addresses(), CLIENT)) {
            c.topic("t", 1, 3, 2);
            client.refresh();
            var to = new TopicPartition("t", 0);
            ByteBuffer batch = new BatchBuilder(64).add(System.currentTimeMillis(), null, b("pay 10")).add(System.currentTimeMillis(), null, b("pay 20")).build(Compression.NONE, 4711, 0);
            assertFalse(produce(client, to, batch).duplicate);
            assertEquals(new Answer(0, true), produce(client, to, batch));
            int leader = c.leader("t", 0);
            c.kill(leader);
            until("a new leader", () -> c.leader("t", 0) > 0 && c.leader("t", 0) != leader);
            until("the client knows it", () -> {
                try {
                    return client.refresh().partition("t", 0).orElseThrow().leader() != leader;
                } catch (IOException e) {
                    return false;
                }
            });
            assertEquals(new Answer(0, true), produce(client, to, batch), "the new leader learned the sequence numbers from the log");
            assertEquals(2, client.offset(to, Broker.LATEST));
        }
    }

    private record Answer(long offset, boolean duplicate) {}

    /** Nobody repeats here but this loop, and only while the new leader does not know yet that it leads: then nothing was stored. */
    private static Answer produce(ClusterClient client, TopicPartition to, ByteBuffer batch) throws Exception {
        for (long until = System.nanoTime() + 10_000_000_000L; ; Thread.sleep(20)) {
            try {
                var in = client.connectionTo(client.leaderOf(to), "test").call(Api.PRODUCE, new Out().i8(-1).i32(5000).str(to.topic()).i32(to.partition()).bytes(batch.duplicate()), 8000);
                return new Answer(in.i64(), in.bool());
            } catch (QueueException e) {
                if (e.code != ErrorCode.NOT_LEADER || System.nanoTime() > until) throw e;
                client.refresh();
            }
        }
    }

    @Test
    void producersAreRefusedWhileTooFewReplicasAreInSyncAndGoOnWhenOneReturns() throws Exception {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 1, 3, 2);
            int leader = c.leader("t", 0), a = leader % 3 + 1, b = a % 3 + 1;
            c.kill(a);
            c.kill(b);
            until("the leader is alone", () -> c.state("t", 0).inSync().equals(List.of(leader)));
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT.withDeliveryTimeout(1000))) {
                var e = assertThrows(CompletionException.class, () -> p.send("t", null, b("x")).join());
                assertEquals(ErrorCode.NOT_ENOUGH_REPLICAS, ((QueueException) e.getCause()).code);
                c.start(a);
                until("two in sync", () -> c.state("t", 0).inSync().size() == 2);
                p.send("t", null, b("y")).join();
            }
            assertEquals(List.of("y"), texts(Trial.readAll(c.addresses(), CLIENT, "t")));
        }
    }

    @Test
    void aDeadControllerStopsNoMessageAndForgetsNothing() throws Exception {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 3, 3, 2);
            c.controller.close();
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT)) {
                for (int i = 0; i < 100; i++) p.send("t", b("k" + i), b("v" + i)).join();
            }
            assertEquals(100, Trial.readAll(c.addresses(), CLIENT, "t").size());
            c.startController();
            assertTrue(c.controller.view().topics().containsKey("t"));
            int leader = c.leader("t", 0);
            c.kill(leader);
            until("the new controller elects", () -> c.leader("t", 0) != leader);
        }
    }

    @Test
    void anOrderlyShutdownHandsOverWithoutWaitingForTheSession() throws Exception {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 1, 3, 2);
            int leader = c.leader("t", 0);
            c.brokers.remove(leader).close();
            assertTrue(c.leader("t", 0) != leader, "already moved when close returns");
        }
    }

    @Test
    void aGroupSharesTheWorkAndHandsOverWithoutLossOrTwoReaders() throws Exception {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 6, 3, 2);
            int total = 3000;
            Set<String> seen = ConcurrentHashMap.newKeySet();
            Map<TopicPartition, String> reading = new ConcurrentHashMap<>();
            var clash = new java.util.concurrent.atomic.AtomicReference<String>();
            var stop = new java.util.concurrent.atomic.AtomicBoolean();
            var members = new ArrayList<Thread>();
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT)) {
                for (int m = 0; m < 3; m++) {
                    String name = "member-" + m;
                    boolean crashes = m == 1;
                    members.add(Thread.ofPlatform().start(() -> {
                        var watch = new Consumer.Rebalance() {
                            @Override public void assigned(java.util.Collection<TopicPartition> got) {
                                for (var x : got) {
                                    String other = reading.put(x, name);
                                    if (other != null && !other.equals("crashed")) clash.set(x + " read by " + other + " and " + name);
                                }
                            }
                            @Override public void revoked(java.util.Collection<TopicPartition> gone) { gone.forEach(reading::remove); }
                            @Override public void lost(java.util.Collection<TopicPartition> gone) { gone.forEach(x -> reading.remove(x, name)); }
                        };
                        var consumer = new Consumer(c.addresses(), CLIENT, Consumer.Options.group("g").withMaxPollRecords(20), watch);
                        consumer.subscribe("t");
                        int handled = 0;
                        while (!stop.get()) {
                            var got = consumer.poll(100);
                            for (var x : got) seen.add(x.message().valueText());
                            handled += got.size();
                            if (crashes && handled > 200) {
                                reading.replaceAll((k, v) -> v.equals(name) ? "crashed" : v);
                                consumer.kill();            // without a commit of the last messages: somebody must read them again
                                return;
                            }
                            if (!got.isEmpty()) consumer.commit();
                        }
                        consumer.close();
                    }));
                    for (int i = 0; i < total / 3; i++) p.send("t", b("k" + i), b(name + "/" + i));
                    Thread.sleep(400);
                }
                p.flush();
            }
            until("everything was read", () -> seen.size() == total);
            stop.set(true);
            for (Thread t : members) t.join();
            assertEquals(null, clash.get());
        }
    }

    @Test
    void closingTellsTheListenerBeforeOthersGetThePartitions() throws Exception {
        try (var c = new TestCluster(dir, 3); var client = new ClusterClient(c.addresses(), CLIENT)) {
            c.topic("t", 4, 3, 2);
            var ownersDuringTheCall = new ArrayList<Set<TopicPartition>>();
            var given = new HashSet<TopicPartition>();
            var first = new Consumer(c.addresses(), CLIENT, Consumer.Options.group("g"), new Consumer.Rebalance() {
                @Override public void revoked(java.util.Collection<TopicPartition> gone) {
                    given.addAll(gone);
                    var held = new HashSet<TopicPartition>();
                    client.describeGroup("g").members().values().forEach(held::addAll);
                    ownersDuringTheCall.add(held);
                }
            });
            first.subscribe("t");
            until("it has all four", () -> { first.poll(20); return first.assignment().size() == 4; });
            var all = first.assignment();
            first.close();
            assertEquals(all, given);
            assertEquals(List.of(all), ownersDuringTheCall, "still its own while it saves its results");
            assertTrue(client.describeGroup("g").members().isEmpty());
        }
    }

    /** Granted and taken away between two calls of poll: the application never saw these partitions, but they must be given back all the same. */
    @Test
    void partitionsTakenAwayBeforeTheFirstPollAreGivenBack() throws Exception {
        try (var c = new TestCluster(dir, 3); var client = new ClusterClient(c.addresses(), CLIENT);
             var slow = new Consumer(c.addresses(), CLIENT, Consumer.Options.group("g")); var second = new Consumer(c.addresses(), CLIENT, Consumer.Options.group("g"))) {
            c.topic("t", 6, 3, 2);
            slow.subscribe("t");                            // its heartbeat runs, but it does not poll yet
            until("all granted to the slow one", () -> client.describeGroup("g").members().values().stream().anyMatch(s -> s.size() == 6));
            second.subscribe("t");
            second.poll(1000);
            until("three each", () -> { slow.poll(20); second.poll(20); return slow.assignment().size() == 3 && second.assignment().size() == 3; });
        }
    }

    @Test
    void savedPositionsSurviveTheirCoordinator() throws Exception {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 2, 3, 2);
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT)) {
                for (int i = 0; i < 100; i++) p.send("t", b("k" + i), b("v" + i));
            }
            int first = readAsMember(c, 100);
            assertEquals(100, first);
            int coordinator = c.leader("__offsets", com.jkbootup.queue.cluster.ClusterView.coordinatorPartition("g", 2));
            c.kill(coordinator);
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT)) {
                p.send("t", b("k"), b("after")).join();
            }
            assertEquals(1, readAsMember(c, 1), "goes on behind the saved position");
            try (var client = new ClusterClient(c.addresses(), CLIENT)) {
                assertEquals(101, client.describeGroup("g").positions().values().stream().mapToLong(x -> x).sum());
            }
        }
    }

    private int readAsMember(TestCluster c, int expected) {
        int n = 0;
        try (var consumer = new Consumer(c.addresses(), CLIENT, Consumer.Options.group("g"))) {
            consumer.subscribe("t");
            long end = System.nanoTime() + 20_000_000_000L;
            while (n < expected && System.nanoTime() < end) n += consumer.poll(200).size();
            n += consumer.poll(300).size();
            consumer.commit();
        }
        return n;
    }

    @Test
    void aStuckMemberMayNotMoveTheGroupBack() throws Exception {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 1, 3, 2);
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT)) {
                for (int i = 0; i < 10; i++) p.send("t", null, b("v" + i));
            }
            var lost = new HashSet<TopicPartition>();
            try (var stuck = new Consumer(c.addresses(), CLIENT, Consumer.Options.group("g").withMaxPollRecords(3).withMaxPollGap(300), new Consumer.Rebalance() {
                @Override public void lost(java.util.Collection<TopicPartition> gone) { lost.addAll(gone); }
            })) {
                stuck.subscribe("t");
                until("it reads", () -> !stuck.poll(100).isEmpty());
                Thread.sleep(800);                          // a long pause in the middle of its work
                assertEquals(10, readAsMember(c, 10));      // the group went on
                var e = assertThrows(QueueException.class, stuck::commit);
                assertEquals(ErrorCode.UNKNOWN_MEMBER, e.code);
                stuck.poll(50);
                assertEquals(Set.of(new TopicPartition("t", 0)), lost);
            }
            try (var client = new ClusterClient(c.addresses(), CLIENT)) {
                assertEquals(10L, client.positions("g", List.of(new TopicPartition("t", 0))).get(new TopicPartition("t", 0)));
            }
        }
    }

    @Test
    void aReaderThatWasAwayTooLongGoesOnAtTheOldestMessageLeft() throws Exception {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 1, 3, 2, LogConfig.DEFAULT.withSegmentBytes(2048).withRetention(-1, 6000));
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT.withBatch(500, 0))) {
                for (int i = 0; i < 500; i++) p.send("t", null, b("value number " + i));
            }
            var to = new TopicPartition("t", 0);
            try (var client = new ClusterClient(c.addresses(), CLIENT); var reader = new Consumer(c.addresses(), CLIENT, new Consumer.Options(null, Consumer.Start.EARLIEST, 100, 1 << 20, 1 << 20, 100, 60_000))) {
                until("old segments are gone", () -> client.offset(to, Broker.EARLIEST) > 100);
                reader.assign(List.of(to));
                reader.seek(to, 0);
                var got = new ArrayList<Consumer.Received>();
                until("something was read", () -> got.addAll(reader.poll(100)));
                assertTrue(got.getFirst().message().offset() > 100);
                for (var b : c.brokers.values()) until("followers delete too", () -> b.partitions().stream().filter(x -> x.topic().equals("t")).allMatch(x -> x.logStart() > 100));
            }
        }
    }

    @Test
    void aFollowerThatMissedDeletedMessagesStartsAgain() throws Exception {
        try (var c = new TestCluster(dir, 3)) {
            c.topic("t", 1, 3, 2, LogConfig.DEFAULT.withSegmentBytes(2048).withRetention(-1, 4000));
            int away = c.leader("t", 0) % 3 + 1;
            c.kill(away);
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT.withBatch(500, 0))) {
                for (int i = 0; i < 500; i++) p.send("t", null, b("value number " + i));
            }
            Thread.sleep(500);
            c.start(away);
            until("back in sync", () -> c.state("t", 0).inSync().size() == 3);
            var mine = c.brokers.get(away).partitions().stream().filter(x -> x.topic().equals("t")).findFirst().orElseThrow();
            assertTrue(mine.logStart() > 0);
            assertEquals(500, mine.logEnd());
        }
    }

    @Test
    void flushOnEveryAppendStillCommits() throws Exception {
        try (var c = new TestCluster(dir, 3, true)) {
            c.topic("t", 2, 3, 2);
            try (var p = new Producer(c.addresses(), CLIENT, Producer.Options.DEFAULT)) {
                for (int i = 0; i < 300; i++) p.send("t", b("k" + i), b("v" + i));
            }
            assertEquals(300, Trial.readAll(c.addresses(), CLIENT, "t").size());
        }
    }
}
