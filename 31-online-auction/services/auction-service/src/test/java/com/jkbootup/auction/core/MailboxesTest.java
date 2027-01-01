package com.jkbootup.auction.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class MailboxesTest {
    final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach void stop() { workers.shutdownNow(); }

    @Test void oneWorkerPerKeyAndNothingLostUnderManyThreads() throws Exception {
        Map<Integer, AtomicInteger> inside = new ConcurrentHashMap<>();
        Map<Integer, List<Integer>> seen = new ConcurrentHashMap<>();
        var overlap = new AtomicInteger();
        var boxes = new Mailboxes<Integer, Integer, Integer>(workers, 16, 100_000, (key, batch) -> {
            if (inside.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet() > 1) overlap.incrementAndGet();
            seen.computeIfAbsent(key, k -> new ArrayList<>()).addAll(batch);          // a plain list: only safe if the promise holds
            Thread.yield();
            inside.get(key).decrementAndGet();
            return batch.stream().map(i -> i * 2).toList();
        });
        List<CompletableFuture<Integer>> replies = Collections.synchronizedList(new ArrayList<>());
        try (var senders = Executors.newFixedThreadPool(8)) {
            for (int t = 0; t < 8; t++) {
                int from = t * 5_000;
                senders.execute(() -> { for (int i = from; i < from + 5_000; i++) { int n = i; replies.add(boxes.submit(n % 5, n).thenApply(r -> { assertThat(r).isEqualTo(n * 2); return r; })); } });
            }
        }
        CompletableFuture.allOf(replies.toArray(CompletableFuture[]::new)).get(20, TimeUnit.SECONDS);
        assertThat(overlap).hasValue(0);
        assertThat(seen.values().stream().mapToInt(List::size).sum()).isEqualTo(40_000);
        for (int i = 0; i < 100 && boxes.activeKeys() > 0; i++) Thread.sleep(10);
        assertThat(boxes.activeKeys()).as("idle keys use no memory").isZero();
    }

    @Test void orderOfArrivalIsKeptAndBatchesGrowWhileTheWorkerIsBusy() throws Exception {
        var release = new CountDownLatch(1);
        List<List<Integer>> batches = Collections.synchronizedList(new ArrayList<>());
        var boxes = new Mailboxes<String, Integer, Integer>(workers, 4, 100, (key, batch) -> {
            batches.add(batch);
            try { release.await(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
            return batch;
        });
        var last = boxes.submit("a", 0);
        while (batches.isEmpty()) Thread.sleep(1);
        for (int i = 1; i <= 9; i++) last = boxes.submit("a", i);
        release.countDown();
        last.get(5, TimeUnit.SECONDS);
        assertThat(batches).containsExactly(List.of(0), List.of(1, 2, 3, 4), List.of(5, 6, 7, 8), List.of(9));
    }

    @Test void aFullMailboxRefusesInsteadOfGrowing() throws Exception {
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        var boxes = new Mailboxes<String, Integer, Integer>(workers, 1, 2, (key, batch) -> {
            started.countDown();
            try { release.await(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
            return batch;
        });
        var running = boxes.submit("a", 1);
        started.await();
        var second = boxes.submit("a", 2);
        var third = boxes.submit("a", 3);
        assertThatThrownBy(() -> boxes.submit("a", 4).get()).hasCauseInstanceOf(Mailboxes.FullException.class);
        assertThat(boxes.waiting()).isEqualTo(2);
        release.countDown();
        CompletableFuture.allOf(running, second, third).get(5, TimeUnit.SECONDS);
    }

    @Test void aFailedBatchFailsItsOwnBidsOnlyAndTheKeyGoesOn() throws Exception {
        var boxes = new Mailboxes<String, Integer, Integer>(workers, 8, 100, (key, batch) -> {
            if (batch.contains(13)) throw new IllegalStateException("database away");
            return batch;
        });
        assertThatThrownBy(() -> boxes.submit("a", 13).get(5, TimeUnit.SECONDS)).hasRootCauseMessage("database away");
        assertThat(boxes.submit("a", 14).get(5, TimeUnit.SECONDS)).isEqualTo(14);
    }

    @Test void aSlowKeyDoesNotHoldUpAnother() throws Exception {
        var release = new CountDownLatch(1);
        var boxes = new Mailboxes<String, Integer, Integer>(workers, 8, 100, (key, batch) -> {
            if (key.equals("slow")) try { release.await(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
            return batch;
        });
        var slow = boxes.submit("slow", 1);
        assertThat(boxes.submit("fast", 2).get(5, TimeUnit.SECONDS)).isEqualTo(2);
        assertThat(slow).isNotDone();
        release.countDown();
        slow.get(5, TimeUnit.SECONDS);
    }
}
