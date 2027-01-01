package com.jkbootup.locks.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.locks.compare.DatabaseLock;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;

/** Fencing on a real PostgreSQL. */
@Tag("containers")
@Timeout(180)
class StockStoreTest {
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:18.7-alpine");
    private StockStore store;

    @BeforeAll
    static void startDatabase() {
        DB.start();
    }

    @AfterAll
    static void stopDatabase() {
        DB.stop();
    }

    @BeforeEach
    void table() throws Exception {
        store = new StockStore(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
        store.createTable();
        store.reset("lamp", 100);
    }

    @Test
    void withoutTheTokenTheLateWriteWins() throws Exception {
        int slow = store.read("lamp");
        store.write("lamp", store.read("lamp") + 30);
        store.write("lamp", slow + 50);
        assertEquals(150, store.read("lamp"));
    }

    @Test
    void withTheTokenTheLateWriteIsRefused() throws Exception {
        int slow = store.claim("lamp", 7);
        store.write("lamp", store.claim("lamp", 8) + 30, 8);
        assertThrows(StaleTokenException.class, () -> store.write("lamp", slow + 50, 7));
        store.write("lamp", store.claim("lamp", 9) + 50, 9);
        assertEquals(180, store.read("lamp"));
    }

    @Test
    void readingWithTheTokenAlreadyShutsOutTheOldHolder() throws Exception {
        store.claim("lamp", 7);
        store.claim("lamp", 8);
        assertThrows(StaleTokenException.class, () -> store.write("lamp", 1, 7));
        assertThrows(StaleTokenException.class, () -> store.claim("lamp", 7));
    }

    @Test
    void aHolderMayWriteMoreThanOnce() throws Exception {
        store.write("lamp", 1, 7);
        store.write("lamp", 2, 7);
        assertEquals(2, store.read("lamp"));
    }

    @Test
    void aRowAsALockHasOneHolderAndAGrowingToken() throws Exception {
        try (Connection a = connect(); Connection b = connect()) {
            DatabaseLock.createTable(a);
            DatabaseLock first = new DatabaseLock(a);
            DatabaseLock second = new DatabaseLock(b);
            assertEquals(OptionalLong.of(1), first.acquire("x", "a", 60_000));
            assertEquals(OptionalLong.empty(), second.acquire("x", "b", 60_000));
            assertTrue(first.release("x", 1));
            assertFalse(first.release("x", 1));
            assertEquals(OptionalLong.of(2), second.acquire("x", "b", 50));
            Thread.sleep(100);
            assertEquals(OptionalLong.of(3), first.acquire("x", "a", 60_000), "the lease of b is over");
            assertFalse(second.release("x", 2));
        }
    }

    @Test
    void aRowAsALockLetsOneOfManyThrough() throws Exception {
        AtomicInteger winners = new AtomicInteger();
        try (Connection c = connect()) {
            DatabaseLock.createTable(c);
        }
        Thread[] threads = new Thread[12];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = Thread.startVirtualThread(() -> {
                try (Connection c = connect()) {
                    if (new DatabaseLock(c).acquire("race", "x", 60_000).isPresent()) winners.incrementAndGet();
                } catch (Exception e) {
                    winners.addAndGet(100);
                }
            });
        }
        for (Thread t : threads) t.join();
        assertEquals(1, winners.get());
    }

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
    }
}
