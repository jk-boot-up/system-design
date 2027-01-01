package com.jkbootup.locks.table;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The reason for fencing tokens, step by step. A client takes the lock, reads, and is paused; its lease ends; another client does its work; the
 * first one wakes up and writes what it computed from the old value.
 */
class PausedClientTest {
    /** Stock of one product. The right answer after adding 50 and 30 to 100 is 180. */
    private static final class Store {
        int quantity = 100;
        long fence;

        /** Reads for somebody who intends to write, and from then on refuses everybody with an older token. */
        int claim(long token) {
            fence = Math.max(fence, token);
            return quantity;
        }

        boolean write(long token, int value) {
            if (token < fence) return false;
            fence = token;
            quantity = value;
            return true;
        }
    }

    private final LockTable table = new LockTable(e -> { });
    private final Store store = new Store();

    @BeforeEach
    void sessions() {
        table.apply(new Command.OpenSession("slow", "p", "slow", 5_000));
        table.apply(new Command.OpenSession("quick", "p", "quick", 5_000));
    }

    private long take(String session, long request) {
        return table.apply(new Command.Acquire(session, "p", request, "stock/lamp", true)).token();
    }

    @Test
    void withoutATokenAnUpdateIsLost() {
        take("slow", 1);
        int seenBySlow = store.quantity;
        table.apply(new Command.ExpireSession("slow"));         // the pause was longer than the lease
        take("quick", 1);
        store.quantity = store.quantity + 30;
        store.quantity = seenBySlow + 50;                       // the first client wakes up; the lock did all it could
        assertEquals(150, store.quantity, "thirty pieces are gone");
    }

    @Test
    void withATokenTheLateWriteIsRefusedAndRepeated() {
        long old = take("slow", 1);
        int seenBySlow = store.claim(old);
        table.apply(new Command.ExpireSession("slow"));
        long newer = take("quick", 1);
        assertTrue(store.write(newer, store.claim(newer) + 30));
        table.apply(new Command.Release("quick", "p", "stock/lamp", newer));
        assertFalse(store.write(old, seenBySlow + 50));

        table.apply(new Command.OpenSession("slow-again", "p", "slow", 5_000));
        long third = take("slow-again", 1);
        assertTrue(store.write(third, store.claim(third) + 50));
        assertEquals(180, store.quantity);
    }

    /** A detail that is easy to miss: checking the token only when writing leaves a gap between the new holder's read and its write. */
    @Test
    void theNewHolderMustShowItsTokenAlreadyWhenItReads() {
        long old = take("slow", 1);
        int seenBySlow = store.claim(old);
        table.apply(new Command.ExpireSession("slow"));
        long newer = take("quick", 1);

        int seenByQuick = store.quantity;                        // reads without showing the token
        assertTrue(store.write(old, seenBySlow + 50), "the store has not heard of the newer token yet");
        assertTrue(store.write(newer, seenByQuick + 30));
        assertEquals(130, store.quantity, "the late write was accepted, reported as done, and then overwritten");

        store.quantity = 100;
        long third = table.apply(new Command.Release("quick", "p", "stock/lamp", newer)).status() == Result.Status.RELEASED ? take("quick", 2) : 0;
        store.claim(third);                                      // reads with the token
        assertFalse(store.write(newer, 999));
    }
}
