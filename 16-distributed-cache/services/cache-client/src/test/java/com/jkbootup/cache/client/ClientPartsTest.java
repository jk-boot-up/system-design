package com.jkbootup.cache.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class ClientPartsTest {
    private final AtomicLong now = new AtomicLong(1000);

    @Test
    void fiftyCallersOneExecution() throws Exception {
        SingleFlight<String, Integer> flights = new SingleFlight<>();
        AtomicInteger executions = new AtomicInteger(), entered = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<SingleFlight.Outcome<Integer>>> all = new ArrayList<>();
            for (int i = 0; i < 50; i++) all.add(pool.submit(() -> {
                entered.incrementAndGet();
                return flights.run("k", () -> {
                    await(release);
                    return executions.incrementAndGet();
                });
            }));
            while (entered.get() < 50) Thread.sleep(1);
            Thread.sleep(50);                       // all of them are at the door now
            release.countDown();
            for (var f : all) assertThat(f.get().value()).isEqualTo(1);
        }
        assertThat(executions).hasValue(1);
        assertThat(flights.run("k", executions::incrementAndGet).value()).isEqualTo(2);      // nothing is remembered
    }

    @Test
    void whoJoinsAFailedExecutionGetsTheSameFailure() throws Exception {
        SingleFlight<String, Integer> flights = new SingleFlight<>();
        CountDownLatch inside = new CountDownLatch(1), release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var leader = pool.submit(() -> flights.run("k", () -> {
                inside.countDown();
                await(release);
                throw new IllegalStateException("database down");
            }));
            inside.await();
            var follower = pool.submit(() -> flights.run("k", () -> 1));
            Thread.sleep(50);
            release.countDown();
            assertThatThrownBy(leader::get).hasMessageContaining("database down");
            assertThatThrownBy(follower::get).hasMessageContaining("database down");
        }
    }

    @Test
    void afterAChangeNobodyJoinsALoadThatBeganBeforeIt() throws Exception {
        SingleFlight<String, String> flights = new SingleFlight<>();
        CountDownLatch inside = new CountDownLatch(1), release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var old = pool.submit(() -> flights.run("k", () -> {
                inside.countDown();
                await(release);
                return "old";
            }));
            inside.await();
            flights.forget("k");
            assertThat(flights.run("k", () -> "new")).isEqualTo(new SingleFlight.Outcome<>("new", false));
            release.countDown();
            assertThat(old.get().value()).isEqualTo("old");
        }
    }

    @Test
    void theBreakerOpensLetsOneProbeThroughAndCloses() {
        CircuitBreaker b = new CircuitBreaker(3, 300, now::get);
        for (int i = 0; i < 3; i++) {
            assertThat(b.allow()).isTrue();
            b.failed();
        }
        assertThat(b.allow()).isFalse();
        now.addAndGet(300);
        assertThat(b.allow()).isTrue();             // the probe
        assertThat(b.allow()).isFalse();            // nobody else until it is back
        b.failed();
        assertThat(b.allow()).isFalse();
        now.addAndGet(300);
        assertThat(b.allow()).isTrue();
        b.succeeded();
        assertThat(b.allow()).isTrue();
        assertThat(b.isOpen()).isFalse();
    }

    @Test
    void earlyRefreshIsRareFarFromTheEndAndCertainAtTheEnd() {
        SplittableRandom random = new SplittableRandom(7);
        int far = 0, near = 0, draws = 100_000;
        for (int i = 0; i < draws; i++) {
            if (EarlyRefresh.shouldRefresh(10_000, 50, 1, 1 - random.nextDouble())) far++;
            if (EarlyRefresh.shouldRefresh(100, 50, 1, 1 - random.nextDouble())) near++;
        }
        assertThat(far).isZero();                                                   // e to the power of -200
        assertThat(near / (double) draws).isBetween(0.125, 0.145);                  // e to the power of -2 is 0.135
        assertThat(EarlyRefresh.shouldRefresh(0, 50, 1, 0.999)).isTrue();
        assertThat(EarlyRefresh.shouldRefresh(-1, 50, 1, 0.000001)).isFalse();      // no expiry, nothing to refresh
    }

    @Test
    void theNearCacheForgetsInTimeAndStaysSmall() {
        NearCache<Integer> near = new NearCache<>(100, 1000, now::get);
        near.put("k", 1);
        now.addAndGet(999);
        assertThat(near.get("k")).isEqualTo(1);
        now.addAndGet(1);
        assertThat(near.get("k")).isNull();
        for (int i = 0; i < 1000; i++) near.put("k" + i, i);
        assertThat(near.size()).isEqualTo(100);
        near.remove("k999");
        assertThat(near.get("k999")).isNull();
    }

    @Test
    void theEnvelopeKeepsAbsenceAndRefusesForeignBytes() {
        Envelope present = Envelope.decode(new Envelope(false, 37, new byte[]{1, 2}).encode());
        assertThat(present.loadMillis()).isEqualTo(37);
        assertThat(present.payload()).containsExactly(1, 2);
        assertThat(Envelope.decode(new Envelope(true, 5, null).encode()).absent()).isTrue();
        assertThat(Envelope.decode("{\"json\":1}".getBytes())).isNull();
        assertThat(Envelope.decode(new byte[0])).isNull();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
