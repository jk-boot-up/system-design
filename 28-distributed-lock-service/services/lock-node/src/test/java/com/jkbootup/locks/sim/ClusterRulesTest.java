package com.jkbootup.locks.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.locks.core.Reply;
import com.jkbootup.locks.raft.RaftNode.Role;
import com.jkbootup.locks.sim.SimCluster.Node;
import com.jkbootup.locks.table.Command;
import com.jkbootup.locks.table.Result;
import com.jkbootup.locks.table.Result.Status;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** One situation per test, played on the simulated cluster. */
class ClusterRulesTest {
    private static final int TTL = 2_000;

    private static List<Reply> submit(SimCluster c, Node n, Command command) {
        List<Reply> replies = new ArrayList<>();
        n.run(() -> n.server.submit(c.now, command, replies::add));
        return replies;
    }

    private static Result ok(SimCluster c, Node n, Command command) {
        List<Reply> replies = submit(c, n, command);
        c.runFor(300);
        assertEquals(1, replies.size(), "exactly one answer");
        return assertInstanceOf(Reply.Done.class, replies.getFirst()).result();
    }

    private static Command open(String session) {
        return new Command.OpenSession(session, "p", "owner of " + session, TTL);
    }

    private static Command take(String session, long request) {
        return new Command.Acquire(session, "p", request, "lock", true);
    }

    // ---------------------------------------------------------------- elections

    @Test
    void aFreshClusterElectsExactlyOneLeader() {
        SimCluster c = new SimCluster(1, 5, true, 1000);
        Node leader = c.awaitLeader();
        assertTrue(c.now < 2_000, "took " + c.now + " ms");
        c.runFor(200);
        assertEquals(1, c.nodes.values().stream().filter(n -> n.server.raft().role() == Role.LEADER).count());
        c.nodes.values().forEach(n -> assertEquals(leader.id, n.server.raft().leader()));
    }

    @Test
    void anotherNodeTakesOverWhenTheLeaderDies() {
        SimCluster c = new SimCluster(2, 5, true, 1000);
        Node old = c.awaitLeader();
        long term = old.server.raft().term();
        c.crash(old.id);
        long died = c.now;
        Node next = c.awaitLeader();
        assertNotEquals(old.id, next.id);
        assertTrue(next.server.raft().term() > term);
        assertTrue(c.now - died <= 3 * SimCluster.ELECTION_MAX, "took " + (c.now - died) + " ms");
    }

    @Test
    void aNodeThatWasCutOffDoesNotDisturbAHealthyLeader() {
        SimCluster c = new SimCluster(3, 5, true, 1000);
        Node leader = c.awaitLeader();
        long term = leader.server.raft().term();
        int outsider = leader.id % 5 + 1;
        c.isolate(outsider);
        c.runFor(10_000);                                   // about twenty election timeouts alone
        c.heal();
        c.runFor(2_000);
        assertEquals(leader.id, c.leader().id);
        assertEquals(term, c.leader().server.raft().term(), "asking first keeps the term where it was");
    }

    @Test
    void aLeaderWithoutAMajorityStepsDown() {
        SimCluster c = new SimCluster(4, 5, true, 1000);
        Node old = c.awaitLeader();
        c.split(Set.of(old.id, old.id % 5 + 1));
        c.runFor(ELECTIONS);
        assertNotEquals(Role.LEADER, old.server.raft().role());
        assertNotEquals(old.id, c.awaitLeader().id);
    }

    private static final long ELECTIONS = 3 * SimCluster.ELECTION_MAX;

    @Test
    void leadershipIsHandedOverWithoutWaitingForATimeout() {
        SimCluster c = new SimCluster(5, 5, true, 1000);
        Node old = c.awaitLeader();
        c.runFor(200);
        long start = c.now;
        old.run(() -> assertTrue(old.server.raft().handOver()));
        c.runFor(80);
        assertNotEquals(old.id, c.awaitLeader().id);
        assertTrue(c.now - start < SimCluster.ELECTION_MIN, "took " + (c.now - start) + " ms");
    }

    @Test
    void fourNodesSurviveOnlyOneFailureLikeThree() {
        SimCluster c = new SimCluster(6, 4, true, 1000);
        c.awaitLeader();
        c.crash(1);
        assertNotNull(c.awaitLeader());
        c.crash(2);
        c.runFor(5_000);
        assertTrue(c.leader() == null, "two of four are not a majority");
    }

    // ---------------------------------------------------------------- the log

    @Test
    void whatWasAnsweredSurvivesAPowerCutOfTheWholeRoom() {
        SimCluster c = new SimCluster(7, 5, true, 1000);
        Node leader = c.awaitLeader();
        assertEquals(Status.OK, ok(c, leader, open("s1")).status());
        long token = ok(c, leader, take("s1", 1)).token();
        for (int i = 1; i <= 5; i++) c.crash(i);
        for (int i = 1; i <= 5; i++) c.start(i);
        Node next = c.awaitLeader();
        assertEquals(token, next.server.table().lock("lock").token());
    }

    @Test
    void aCommandThatReachedOnlyAMinorityIsNeverReportedAsDone() {
        SimCluster c = new SimCluster(8, 5, true, 1000);
        Node old = c.awaitLeader();
        c.runFor(200);
        c.split(Set.of(old.id, old.id % 5 + 1));
        List<Reply> replies = submit(c, old, open("ghost"));
        c.runFor(ELECTIONS);
        assertEquals(1, replies.size());
        assertInstanceOf(Reply.Unknown.class, replies.getFirst());
        Node next = c.awaitLeader();
        assertEquals(Status.OK, ok(c, next, open("real")).status());
        c.heal();
        c.runFor(1_000);
        for (Node n : c.nodes.values()) {
            assertNull(n.server.table().session("ghost"), "node " + n.id + " must have replaced the entry of the old leader");
            assertNotNull(n.server.table().session("real"));
        }
    }

    @Test
    void aShortAbsenceIsRepairedFromTheLogAndALongOneFromASnapshot() {
        SimCluster c = new SimCluster(9, 5, true, 100);
        Node leader = c.awaitLeader();
        int away = leader.id % 5 + 1;
        c.crash(away);
        for (int i = 0; i < 10; i++) ok(c, leader, open("few-" + i));
        c.start(away);
        c.runFor(1_000);
        assertEquals(0, leader.server.raft().snapshotsSent());
        assertNotNull(c.nodes.get(away).server.table().session("few-9"));

        c.crash(away);
        for (int i = 0; i < 300; i++) submit(c, leader, open("many-" + i));
        c.runFor(1_000);
        c.start(away);
        c.runFor(1_000);
        assertTrue(leader.server.raft().snapshotsSent() > 0);
        assertNotNull(c.nodes.get(away).server.table().session("many-299"));
        assertEquals(leader.server.raft().lastIndex(), c.nodes.get(away).server.raft().appliedIndex());
    }

    @Test
    void commandsThatArriveTogetherShareOneDiskWrite() {
        SimCluster c = new SimCluster(10, 5, true, 1000);
        Node leader = c.awaitLeader();
        c.runFor(200);
        long before = leader.storage.syncs;
        int[] done = {0};
        leader.run(() -> {
            for (int i = 0; i < 100; i++) leader.server.submit(c.now, open("s" + i), r -> done[0]++);
        });
        c.runFor(300);
        assertEquals(100, done[0]);
        assertEquals(1, leader.storage.syncs - before);
    }

    /** The runbook for a lost disk: stop all, give the empty node a copy of the log that is furthest ahead, start all. */
    @Test
    void aLostDiskIsReplacedByACopyOfTheLogThatIsAhead() {
        for (int seed = 100; seed < 140; seed++) {
            SimCluster c = new SimCluster(seed, 5, true, 50);
            Node leader = c.awaitLeader();
            int empty = leader.id % 5 + 1;
            int behind = empty % 5 + 1;
            c.crash(behind);                                    // the lost disk is one of only four copies, and one of three is late
            c.crash(1 + behind % 5);
            for (int i = 0; i < 40; i++) ok(c, leader, new Command.OpenSession("s" + i, "p", "o", 60_000));
            for (int i = 1; i <= 5; i++) c.crash(i);
            SimStorage ahead = c.nodes.values().stream().filter(n -> n.id != empty).map(n -> n.storage)
                    .max(Comparator.comparingLong((SimStorage s) -> s.log().lastTerm()).thenComparingLong(s -> s.log().lastIndex())).orElseThrow();
            c.nodes.get(empty).storage.copyFrom(ahead);
            for (int i = 1; i <= 5; i++) c.start(i);
            Node next = c.awaitLeader();
            for (int i = 0; i < 40; i++) assertNotNull(next.server.table().session("s" + i), "seed " + seed + " lost session " + i);
        }
    }

    // ---------------------------------------------------------------- reads

    @Test
    void aDeposedLeaderDoesNotAnswerALinearizableRead() {
        SimCluster c = new SimCluster(11, 5, true, 1000);
        Node old = c.awaitLeader();
        ok(c, old, open("s1"));
        ok(c, old, take("s1", 1));
        c.isolate(old.id);
        List<Reply> answers = new ArrayList<>();
        old.run(() -> old.server.read(c.now, t -> t.lock("lock"), answers::add));
        c.runFor(ELECTIONS);
        assertInstanceOf(Reply.Unknown.class, answers.getFirst(), "it cannot know whether it is still the leader");

        Node next = c.awaitLeader();
        c.runFor(2 * TTL);                                                 // the majority side ends the lease
        assertNull(next.server.table().lock("lock"));
        assertNotNull(old.server.table().lock("lock"), "a local read on the old leader is out of date, and says nothing about it");
    }

    @Test
    void aReadSeesEverythingThatWasAnsweredBefore() {
        SimCluster c = new SimCluster(12, 5, true, 1000);
        Node leader = c.awaitLeader();
        for (int i = 0; i < 4; i++) {                   // shorter than a lease, whose end would be an entry of its own
            String name = "s" + i;
            ok(c, leader, open(name));
            List<Reply> answers = new ArrayList<>();
            long entries = leader.server.raft().lastIndex();
            leader.run(() -> leader.server.read(c.now, t -> t.session(name) != null, answers::add));
            c.runFor(50);
            assertEquals(List.of(new Reply.Value(true)), answers);
            assertEquals(entries, leader.server.raft().lastIndex(), "a read writes nothing to the log");
        }
    }

    @Test
    void readsThatArriveDuringARoundShareTheNextOne() {
        SimCluster c = new SimCluster(21, 5, true, 1000);
        Node leader = c.awaitLeader();
        c.runFor(200);
        long before = leader.server.raft().rounds();
        int[] done = {0};
        long start = c.now;
        for (int i = 0; i < 200; i++) {                                 // ten reads in every millisecond, each in a turn of its own
            c.at(start + i / 10, () -> leader.run(() -> leader.server.read(c.now, t -> 1, r -> done[0]++)));
        }
        c.runFor(100);
        assertEquals(200, done[0]);
        long rounds = leader.server.raft().rounds() - before;
        assertTrue(rounds <= 15, rounds + " rounds for 200 reads");
    }

    // ---------------------------------------------------------------- leases

    @Test
    void aSessionThatIsNotRenewedLosesItsLockToTheNextInLine() {
        SimCluster c = new SimCluster(13, 5, true, 1000);
        Node leader = c.awaitLeader();
        ok(c, leader, open("s1"));
        long first = ok(c, leader, take("s1", 1)).token();
        ok(c, leader, open("s2"));
        List<Reply> second = new ArrayList<>();
        leader.run(() -> leader.server.acquire(c.now, "s2", "p", 1, "lock", 10_000, second::add));
        for (int i = 0; i < 8; i++) {
            c.runFor(500);
            leader.run(() -> leader.server.keepAlive(c.now, "s2", "p", r -> { }));
        }
        assertEquals(List.of(new Reply.Done(Result.granted(first + 1))), second);
        assertNull(leader.server.table().session("s1"));
    }

    @Test
    void aNewLeaderGivesEverySessionAFullLease() {
        SimCluster c = new SimCluster(14, 5, true, 1000);
        Node old = c.awaitLeader();
        ok(c, old, open("s1"));
        c.runFor(TTL - 700);                                                // most of the lease is used up
        c.crash(old.id);
        Node next = c.awaitLeader();
        c.runFor(TTL - 200);
        assertNotNull(next.server.table().session("s1"), "the new leader cannot know when the last renewal was, so it must not guess");
        c.runFor(600);
        assertNull(next.server.table().session("s1"));
    }

    @Test
    void aLeaderThatIsCutOffDoesNotConfirmARenewal() {
        SimCluster c = new SimCluster(15, 5, true, 1000);
        Node old = c.awaitLeader();
        ok(c, old, open("s1"));
        c.isolate(old.id);
        List<Reply> answers = new ArrayList<>();
        old.run(() -> old.server.keepAlive(c.now, "s1", "p", answers::add));
        c.runFor(ELECTIONS);
        assertInstanceOf(Reply.Unknown.class, answers.getFirst());
    }

    @Test
    void renewalsDoNotTouchTheLog() {
        SimCluster c = new SimCluster(16, 5, true, 1000);
        Node leader = c.awaitLeader();
        ok(c, leader, open("s1"));
        long entries = leader.server.raft().lastIndex();
        long syncs = leader.storage.syncs;
        for (int i = 0; i < 50; i++) {
            leader.run(() -> leader.server.keepAlive(c.now, "s1", "p", r -> { }));
            c.runFor(400);
        }
        assertNotNull(leader.server.table().session("s1"), "twenty seconds with a lease of two");
        assertEquals(entries, leader.server.raft().lastIndex());
        assertEquals(syncs, leader.storage.syncs);
    }

    // ---------------------------------------------------------------- waiting

    @Test
    void aWaitEndsInTimeAndLeavesTheQueue() {
        SimCluster c = new SimCluster(17, 5, true, 1000);
        Node leader = c.awaitLeader();
        ok(c, leader, open("s1"));
        ok(c, leader, take("s1", 1));
        ok(c, leader, open("s2"));
        List<Reply> second = new ArrayList<>();
        leader.run(() -> leader.server.acquire(c.now, "s2", "p", 1, "lock", 500, second::add));
        c.runFor(450);
        assertTrue(second.isEmpty());
        c.runFor(200);
        assertEquals(List.of(new Reply.Done(Result.of(Status.WAIT_ENDED))), second);
        assertEquals(0, leader.server.table().waiting());
    }

    @Test
    void aWaiterKeepsItsPlaceWhenTheLeaderChanges() {
        SimCluster c = new SimCluster(18, 5, true, 1000);
        Node old = c.awaitLeader();
        ok(c, old, open("s1"));
        long token = ok(c, old, take("s1", 1)).token();
        ok(c, old, open("s2"));
        List<Reply> before = new ArrayList<>();
        old.run(() -> old.server.acquire(c.now, "s2", "p", 1, "lock", 30_000, before::add));
        c.runFor(100);
        c.isolate(old.id);
        c.runFor(ELECTIONS);
        assertInstanceOf(Reply.Unknown.class, before.getFirst());

        Node next = c.awaitLeader();
        List<Reply> again = new ArrayList<>();
        next.run(() -> next.server.acquire(c.now, "s2", "p", 1, "lock", 30_000, again::add));        // the same request number
        c.runFor(100);
        assertEquals(1, next.server.table().waiting(), "asking again does not queue twice");
        ok(c, next, new Command.Release("s1", "p", "lock", token));
        assertEquals(List.of(new Reply.Done(Result.granted(token + 1))), again);
    }

    @Test
    void anAcquireWhoseAnswerWasLostReturnsTheSameToken() {
        SimCluster c = new SimCluster(19, 5, true, 1000);
        Node old = c.awaitLeader();
        ok(c, old, open("s1"));
        long token = ok(c, old, take("s1", 1)).token();
        c.crash(old.id);
        Node next = c.awaitLeader();
        assertEquals(Result.granted(token), ok(c, next, take("s1", 1)));
    }

    @Test
    void aFollowerPointsToTheLeader() {
        SimCluster c = new SimCluster(20, 5, true, 1000);
        Node leader = c.awaitLeader();
        c.runFor(200);
        Node follower = c.nodes.get(leader.id % 5 + 1);
        assertEquals(List.of(new Reply.NotLeader(leader.id)), submit(c, follower, open("s1")));
        assertFalse(follower.server.ready());
    }
}
