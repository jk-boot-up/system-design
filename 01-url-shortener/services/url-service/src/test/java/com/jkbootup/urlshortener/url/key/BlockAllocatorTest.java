package com.jkbootup.urlshortener.url.key;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class BlockAllocatorTest {
    @Test
    void touchesTheSourceOncePerBlock() {
        AtomicLong calls = new AtomicLong();
        AtomicLong sequence = new AtomicLong();
        BlockAllocator allocator = new BlockAllocator(() -> { calls.incrementAndGet(); return sequence.getAndAdd(100); }, 100);
        for (int i = 0; i < 250; i++) allocator.nextId();
        assertEquals(3, calls.get());
    }

    @Test
    void idsAreUniqueAcrossThreadsAndInstances() throws Exception {
        AtomicLong sequence = new AtomicLong();
        BlockAllocator a = new BlockAllocator(() -> sequence.getAndAdd(1000), 1000);
        BlockAllocator b = new BlockAllocator(() -> sequence.getAndAdd(1000), 1000);
        Set<Long> ids = ConcurrentHashMap.newKeySet();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) {
            BlockAllocator alloc = t % 2 == 0 ? a : b;
            pool.submit(() -> { for (int i = 0; i < 5000; i++) assertTrue(ids.add(alloc.nextId())); });
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        assertEquals(40_000, ids.size());
    }
}
