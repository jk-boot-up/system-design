package com.jkbootup.queue.broker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.queue.cluster.ClusterView.PartitionState;
import com.jkbootup.queue.log.LogConfig;
import com.jkbootup.queue.log.ManualClock;
import com.jkbootup.queue.log.PartitionLog;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.record.BatchBuilder;
import com.jkbootup.queue.record.Compression;
import com.jkbootup.queue.record.TopicPartition;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The rules of the high watermark and the in-sync set, step by step, without a network. Broker 1 is the one under test. */
class ReplicaTest {
    @TempDir Path dir;
    private final ManualClock clock = new ManualClock();
    private final List<List<Integer>> asked = new ArrayList<>();

    private Replica replica(int id) {
        return new Replica(new TopicPartition("t", 0), PartitionLog.open(dir.resolve("b" + id), LogConfig.DEFAULT, clock), 2, 0, new Replica.Settings(id, false, 1000), clock, (r, seen, wanted, inc) -> asked.add(wanted));
    }

    private static PartitionState state(int leader, int epoch, int version, Integer... inSync) { return new PartitionState(0, leader, epoch, version, List.of(1, 2, 3), List.of(inSync)); }

    private static ByteBuffer batch(String text) { return new BatchBuilder(64).add(1, null, text.getBytes()).build(Compression.NONE, -1, 0); }

    private static ErrorCode codeOf(CompletableFuture<?> f) {
        var e = assertThrows(ExecutionException.class, () -> f.get(2, TimeUnit.SECONDS));
        return ((QueueException) e.getCause()).code;
    }

    private void fetch(Replica leader, int follower, long offset) { leader.readAsReplica(follower, 7, leader.state().leaderEpoch(), offset, -1, 1 << 20).slice().close(); }

    @Test
    void aMessageIsCommittedWhenEveryInSyncReplicaHasAskedForTheNextOne() throws Exception {
        Replica r = replica(1);
        r.apply(state(1, 1, 1, 1, 2, 3));
        fetch(r, 2, 0);
        fetch(r, 3, 0);
        var ack = r.produce(batch("a"), -1);
        assertEquals(0, r.highWatermark());
        fetch(r, 2, 1);
        assertFalse(ack.isDone(), "3 may still miss it");
        assertEquals(0, r.readCommitted(0, 1000).slice().length(), "and a consumer must not see it");
        fetch(r, 3, 1);
        assertEquals(0, ack.get(2, TimeUnit.SECONDS).baseOffset());
        assertEquals(1, r.highWatermark());
    }

    @Test
    void theLeaderWaitsForBothSetsWhileAChangeIsUnderWay() throws Exception {
        Replica r = replica(1);
        r.apply(state(1, 1, 1, 1, 2, 3));
        fetch(r, 2, 0);
        fetch(r, 3, 0);
        r.produce(batch("a"), 1);
        fetch(r, 2, 1);
        clock.now += 1500;
        fetch(r, 2, 1);
        r.dropSlowFollowers();
        assertEquals(List.of(List.of(1, 2)), asked);
        assertEquals(0, r.highWatermark(), "the controller may not have heard, and could still elect 3");
        r.inSyncAnswered(state(1, 1, 1, 1, 2, 3), state(1, 1, 2, 1, 2));
        assertEquals(1, r.highWatermark());
    }

    @Test
    void aFollowerThatCaughtUpIsTakenBackAndCountsAtOnce() {
        Replica r = replica(1);
        r.apply(state(1, 1, 1, 1, 2));
        fetch(r, 2, 0);
        r.produce(batch("a"), 1);
        fetch(r, 2, 1);
        fetch(r, 3, 0);
        assertTrue(asked.isEmpty(), "one message behind");
        fetch(r, 3, 1);
        assertEquals(List.of(List.of(1, 2, 3)), asked);
        r.produce(batch("b"), 1);
        fetch(r, 2, 2);
        assertEquals(1, r.highWatermark(), "3 may already be in the set");
    }

    @Test
    void tooFewReplicasRefuseBeforeAnythingIsWritten() {
        Replica r = replica(1);
        r.apply(state(1, 1, 1, 1));
        assertEquals(ErrorCode.NOT_ENOUGH_REPLICAS, assertThrows(QueueException.class, () -> r.produce(batch("a"), -1)).code);
        assertEquals(0, r.data.end());
        assertTrue(r.produce(batch("a"), 1).isDone(), "acks=1 accepts the risk");
    }

    @Test
    void aSetThatShrinksWhileAProducerWaitsIsReported() {
        Replica r = replica(1);
        r.apply(state(1, 1, 1, 1, 2));
        var ack = r.produce(batch("a"), -1);
        r.apply(state(1, 1, 2, 1));
        assertEquals(ErrorCode.NOT_ENOUGH_REPLICAS_AFTER_APPEND, codeOf(ack));
    }

    @Test
    void waitingProducersLearnAboutANewLeader() {
        Replica r = replica(1);
        r.apply(state(1, 1, 1, 1, 2, 3));
        var ack = r.produce(batch("a"), -1);
        r.apply(state(2, 2, 2, 2, 3));
        assertEquals(ErrorCode.NOT_LEADER, codeOf(ack));
        assertEquals(ErrorCode.NOT_LEADER, assertThrows(QueueException.class, () -> r.produce(batch("b"), 1)).code);
    }

    @Test
    void anOldLeaderCutsWhatOnlyItHad() throws Exception {
        Replica one = replica(1), two = replica(2);
        one.apply(state(1, 1, 1, 1, 2, 3));
        two.apply(state(1, 1, 1, 1, 2, 3));
        one.produce(batch("both"), 1);
        copy(one, two);
        one.produce(batch("only on 1"), 1);
        one.produce(batch("only on 1 too"), 1);

        two.apply(state(2, 2, 2, 2, 3));
        two.produce(batch("new"), 1);
        one.apply(state(2, 2, 2, 2, 3));
        assertEquals(3, one.data.end());
        copy(two, one);                                     // is told where the logs part
        assertEquals(1, one.data.end());
        copy(two, one);
        assertEquals(two.data.end(), one.data.end());
        assertEquals("new", com.jkbootup.queue.record.Batch.at(one.data.read(1, 1000, Long.MAX_VALUE).toBuffer()).messages().getFirst().valueText());
    }

    private void copy(Replica from, Replica to) throws Exception {
        var p = to.position();
        assertNotNull(p);
        var got = from.readAsReplica(other(from), 7, p.epoch(), p.offset(), p.lastEpoch(), 1 << 20);
        if (got.diverged() != null) to.diverged(p.epoch(), got.diverged());
        else to.append(p.epoch(), p.offset(), got.slice().toBuffer(), got.highWatermark(), got.logStart());
        got.slice().close();
    }

    private static int other(Replica leader) { return leader.state().leader() == 1 ? 2 : 1; }

    @Test
    void anAnswerFromTheLastEpochIsDropped() {
        Replica r = replica(2);
        r.apply(state(1, 1, 1, 1, 2, 3));
        var p = r.position();
        r.apply(state(3, 2, 2, 2, 3));
        ByteBuffer late = batch("late");
        r.append(p.epoch(), p.offset(), late, 1, 0);
        assertEquals(0, r.data.end());
        r.apply(state(1, 1, 1, 1, 2, 3));
        assertEquals(3, r.state().leader(), "an old view changes nothing");
        r.apply(state(-1, 3, 3, 3));
        assertNull(r.position());
    }

    @Test
    void aFetchOfAnotherEpochIsRefused() {
        Replica r = replica(1);
        r.apply(state(1, 4, 9, 1, 2, 3));
        assertEquals(ErrorCode.STALE_EPOCH, assertThrows(QueueException.class, () -> r.readAsReplica(2, 7, 3, 0, -1, 100)).code);
    }
}
