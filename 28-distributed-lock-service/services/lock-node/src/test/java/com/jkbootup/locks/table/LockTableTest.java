package com.jkbootup.locks.table;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.locks.table.Result.Status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

class LockTableTest {
    private final List<LockEvent> events = new ArrayList<>();
    private final LockTable table = new LockTable(events::add);

    @BeforeEach
    void sessions() {
        for (String s : List.of("s1", "s2", "s3")) table.apply(new Command.OpenSession(s, "p", "owner-" + s, 10_000));
    }

    private Result take(String session, long request, String lock) {
        return table.apply(new Command.Acquire(session, "p", request, lock, true));
    }

    private Result tryTake(String session, long request, String lock) {
        return table.apply(new Command.Acquire(session, "p", request, lock, false));
    }

    private Result release(String session, String lock, long token) {
        return table.apply(new Command.Release(session, "p", lock, token));
    }

    @Test
    void waitersGetTheLockInTheOrderTheyAsked() {
        assertEquals(Result.granted(1), take("s1", 1, "a"));
        assertEquals(new Result(Status.QUEUED, 0, "owner-s1", 0), take("s2", 1, "a"));
        assertEquals(new Result(Status.QUEUED, 0, "owner-s1", 1), take("s3", 1, "a"));
        release("s1", "a", 1);
        assertEquals("owner-s2", table.lock("a").owner());
        release("s2", "a", 2);
        assertEquals("owner-s3", table.lock("a").owner());
        assertEquals(3, table.lock("a").token());
    }

    @Test
    void tokensKeepGrowingAlthoughAFreeLockIsForgotten() {
        take("s1", 1, "a");
        release("s1", "a", 1);
        assertNull(table.lock("a"));
        assertEquals(0, table.heldLocks());
        assertEquals(Result.granted(2), take("s2", 1, "a"));
    }

    @Test
    void withoutWaitingABusyLockNamesItsHolder() {
        take("s1", 1, "a");
        assertEquals(new Result(Status.BUSY, 0, "owner-s1", 0), tryTake("s2", 1, "a"));
        assertEquals(0, table.waiting());
    }

    @Test
    void askingAgainWithTheSameNumberChangesNothing() {
        take("s1", 1, "a");
        byte[] before = table.snapshot();
        assertEquals(Result.granted(1), take("s1", 1, "a"));
        assertArrayEquals(before, table.snapshot());
    }

    @Test
    void aLateCopyOfAnAcquireCannotTakeTheLockAgain() {
        take("s1", 1, "a");
        release("s1", "a", 1);
        assertEquals(Status.OLD_REQUEST, take("s1", 1, "a").status());
        assertNull(table.lock("a"));
    }

    @Test
    void aLateCopyOfAReleaseCannotFreeANewerHold() {
        take("s1", 1, "a");
        release("s1", "a", 1);
        take("s1", 2, "a");
        assertEquals(Status.NOT_HOLDER, release("s1", "a", 1).status());
        assertEquals(2, table.lock("a").token());
    }

    @Test
    void oneSessionCannotTakeALockTwice() {
        take("s1", 1, "a");
        assertEquals(Status.ALREADY_HELD, take("s1", 2, "a").status());
        take("s2", 1, "a");
        assertEquals(Status.ALREADY_HELD, take("s2", 2, "a").status());
    }

    @Test
    void anExpiredSessionLosesEverythingAndTheNextInLineIsServed() {
        take("s1", 1, "a");
        take("s1", 2, "b");
        take("s2", 1, "a");
        take("s2", 2, "c");
        take("s1", 3, "c");
        table.apply(new Command.ExpireSession("s1"));
        assertNull(table.session("s1"));
        assertEquals("owner-s2", table.lock("a").owner());
        assertNull(table.lock("b"));
        assertEquals(0, table.lock("c").waiters());
        assertEquals(0, table.waiting());
        assertEquals(Status.NO_SESSION, take("s1", 4, "d").status());
        assertTrue(events.stream().anyMatch(e -> e.type() == LockEvent.Type.LEASE_EXPIRED && e.lock().equals("a") && e.token() == 1));
    }

    @Test
    void theEndOfAWaitThatComesTooLateReportsTheGrant() {
        take("s1", 1, "a");
        take("s2", 1, "a");
        release("s1", "a", 1);
        assertEquals(Result.granted(2), table.apply(new Command.StopWaiting("s2", 1, "a")));
        assertEquals("owner-s2", table.lock("a").owner());
    }

    @Test
    void anotherClientCannotUseASession() {
        take("s1", 1, "a");
        assertEquals(Status.FORBIDDEN, table.apply(new Command.OpenSession("s1", "thief", "x", 1000)).status());
        assertEquals(Status.FORBIDDEN, table.apply(new Command.Acquire("s1", "thief", 2, "b", true)).status());
        assertEquals(Status.FORBIDDEN, table.apply(new Command.Release("s1", "thief", "a", 1)).status());
        assertEquals(Status.FORBIDDEN, table.apply(new Command.CloseSession("s1", "thief")).status());
        assertEquals(1, table.lock("a").token());
    }

    @Test
    void aSessionCannotCollectLocksWithoutLimit() {
        for (int i = 1; i <= LockTable.MAX_LOCKS_PER_SESSION; i++) assertEquals(Status.GRANTED, take("s1", i, "l" + i).status());
        assertEquals(Status.LIMIT, take("s1", 5_000, "one-more").status());
        assertNull(table.lock("one-more"));
    }

    @Test
    void locksAreListedByPrefix() {
        take("s1", 1, "jobs/a");
        take("s1", 2, "jobs/b");
        take("s1", 3, "jobsX");
        assertEquals(List.of("jobs/a", "jobs/b"), table.locks("jobs/", 10).stream().map(LockTable.LockView::name).toList());
        assertEquals(1, table.locks("jobs/", 1).size());
    }

    /** The same random commands on two tables, one of which is saved and restored all the time, must give the same answers, events and bytes. */
    @Test
    void aRestoredTableBehavesLikeTheOriginal() {
        Random random = new Random(42);
        List<LockEvent> otherEvents = new ArrayList<>();
        events.clear();
        LockTable other = new LockTable(otherEvents::add);
        other.restore(table.snapshot());
        Map<String, Long> newest = new HashMap<>();
        for (int i = 0; i < 20_000; i++) {
            String s = "s" + (1 + random.nextInt(8));
            String lock = "l" + random.nextInt(5);
            Command c = switch (random.nextInt(12)) {
                case 0 -> new Command.OpenSession(s, "p", "o", 5_000);
                case 1 -> random.nextInt(4) == 0 ? new Command.CloseSession(s, "p") : new Command.ExpireSession(s);
                case 2, 3, 4 -> new Command.Release(s, "p", lock, table.lock(lock) == null ? 1 : table.lock(lock).token());
                case 5 -> new Command.StopWaiting(s, newest.getOrDefault(s, 0L), lock);
                default -> new Command.Acquire(s, "p", newest.merge(s, 1L, Long::sum), lock, random.nextBoolean());
            };
            assertEquals(table.apply(i, c.encode()), other.apply(i, c.encode()));
            if (i % 50 == 0) {
                byte[] saved = other.snapshot();
                other = new LockTable(otherEvents::add);
                other.restore(saved);
            }
            assertEquals(table.waiting(), other.waiting());
        }
        assertArrayEquals(table.snapshot(), other.snapshot());
        assertEquals(events, otherEvents);
        assertTrue(table.lastToken() > 1_000);
    }

    @Test
    void anUnknownCommandStopsTheNode() {
        assertThrows(IllegalStateException.class, () -> table.apply(1, new byte[] {99}));
    }
}
