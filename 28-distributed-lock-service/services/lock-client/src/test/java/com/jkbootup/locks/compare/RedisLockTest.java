package com.jkbootup.locks.compare;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.containers.GenericContainer;

import redis.clients.jedis.RedisClient;

/** What the usual Redis lock does well, and the two things it does not promise. */
@Tag("containers")
@Timeout(180)
class RedisLockTest {
    @Test
    void itExcludesOthersUntilTheKeyIsGone() throws Exception {
        try (GenericContainer<?> c = new GenericContainer<>("redis:8.4.8-alpine").withExposedPorts(6379).withCommand("redis-server", "--save", "", "--appendonly", "no")) {
            c.start();
            try (RedisClient redis = RedisClient.create(c.getHost(), c.getMappedPort(6379))) {
                RedisLock lock = new RedisLock(redis);
                assertTrue(lock.acquire("x", "a", 60_000));
                assertFalse(lock.acquire("x", "b", 60_000));
                assertFalse(lock.release("x", "b"), "only the holder can release");
                assertTrue(lock.release("x", "a"));

                assertTrue(lock.acquire("x", "a", 60));
                Thread.sleep(120);
                assertTrue(lock.acquire("x", "b", 60_000), "a may still be at work, and nothing tells it or the store");

                // Emptying the server stands for a restart without persistence, or a failover to a replica that had not received the key yet.
                assertTrue(lock.acquire("y", "a", 60_000));
                redis.flushAll();
                assertTrue(lock.acquire("y", "b", 60_000), "two holders, although the first lease has almost a minute left");
            }
        }
    }
}
