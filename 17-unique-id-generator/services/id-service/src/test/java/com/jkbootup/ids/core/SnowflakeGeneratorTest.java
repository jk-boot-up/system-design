package com.jkbootup.ids.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.ids.core.IdRefusedException.Reason;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SnowflakeGeneratorTest {
    static final long T0 = IdLayout.EPOCH_MS + 31_536_000_000L;
    static final long MINUTE = 60_000;

    final AtomicLong now = new AtomicLong(T0);
    final SnowflakeGenerator g = generator(0);

    SnowflakeGenerator generator(long maxWait) {
        SnowflakeGenerator g = new SnowflakeGenerator(now::get, 50, maxWait);
        g.open(new WorkerWindow(7, 1, T0 - MINUTE, T0 + MINUTE, -1));
        return g;
    }

    static long millis(long id) {
        return IdLayout.parse(id).time().toEpochMilli();
    }

    static void assertRefused(Reason reason, Runnable r) {
        assertThatThrownBy(r::run).isInstanceOfSatisfying(IdRefusedException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @Test
    void anIdentifierCarriesTheClockAndTheWorker() {
        IdLayout.Parts p = IdLayout.parse(g.next());
        assertThat(p.time().toEpochMilli()).isEqualTo(T0);
        assertThat(p.worker()).isEqualTo(7);
    }

    @Test
    void eightThreadsNeverGetTheSameIdentifierAndEachSeesThemGrow() throws Exception {
        SnowflakeGenerator real = new SnowflakeGenerator(System::currentTimeMillis, 50, 1000);
        real.open(new WorkerWindow(7, 1, 0, Long.MAX_VALUE - 1, -1));
        long[] all = inParallel(8, () -> {
            long[] mine = new long[50_000];
            for (int i = 0; i < mine.length; i++) mine[i] = real.next();
            for (int i = 1; i < mine.length; i++) assertThat(mine[i]).isGreaterThan(mine[i - 1]);
            return mine;
        });
        assertThat(Arrays.stream(all).distinct().count()).isEqualTo(400_000);
    }

    @Test
    void batchesAndSinglesFromManyThreadsDoNotOverlap() throws Exception {
        SnowflakeGenerator real = new SnowflakeGenerator(System::currentTimeMillis, 50, 1000);
        real.open(new WorkerWindow(7, 1, 0, Long.MAX_VALUE - 1, -1));
        long[] all = inParallel(8, () -> {
            List<Long> mine = new ArrayList<>();
            for (int i = 0; i < 500; i++) for (long id : real.next(1 + i % 97).toArray()) mine.add(id);
            return mine.stream().mapToLong(Long::longValue).toArray();
        });
        assertThat(Arrays.stream(all).distinct().count()).isEqualTo(all.length);
    }

    @Test
    void aFullMillisecondCarriesIntoTheNextOne() {
        long[] ids = g.next(5000).toArray();
        assertThat(ids).isSorted().doesNotHaveDuplicates();
        assertThat(millis(ids[0])).isEqualTo(T0);
        assertThat(millis(ids[4999])).isEqualTo(T0 + 1);        // identifier time is one millisecond ahead of the clock now
    }

    @Test
    void aStandingClockGivesOutTheDriftBudgetAndThenRefuses() {
        int count = 0;
        try {
            while (true) {
                g.next();
                count++;
            }
        } catch (IdRefusedException e) {
            assertThat(e.reason()).isEqualTo(Reason.CLOCK_BEHIND);
            assertThat(e.retryAfterMs()).isEqualTo(1);
        }
        // 51 milliseconds (this one and 50 ahead) of 4096, less where the sequence of the first one began
        assertThat(count).isEqualTo(51 * 4096 - WorkerWindow.spread(T0 - IdLayout.EPOCH_MS));
        now.incrementAndGet();
        g.next();
    }

    @Test
    void aSmallStepBackIsAbsorbedAndOrderIsKept() {
        long before = g.next();
        now.addAndGet(-40);
        long after = g.next();
        assertThat(after).isEqualTo(before + 1);
        now.addAndGet(41);
        assertThat(g.next()).isGreaterThan(after);
    }

    @Test
    void aLargeStepBackIsRefusedUntilTheClockHasCaughtUp() {
        long before = g.next();
        now.addAndGet(-5000);
        assertThatThrownBy(g::next).isInstanceOfSatisfying(IdRefusedException.class, e -> {
            assertThat(e.reason()).isEqualTo(Reason.CLOCK_BEHIND);
            assertThat(e.retryAfterMs()).isEqualTo(4950);
        });
        now.addAndGet(4950);
        assertThat(g.next()).isGreaterThan(before);
    }

    @Test
    void aStepBackJustOverTheBudgetIsWaitedFor() {
        AtomicLong reads = new AtomicLong();
        SnowflakeGenerator waiting = new SnowflakeGenerator(() -> T0 + (reads.incrementAndGet() == 1 ? 0 : -60 + 4 * reads.get()), 50, 100);
        waiting.open(new WorkerWindow(7, 1, T0 - MINUTE, T0 + MINUTE, -1));
        long before = waiting.next();
        assertThat(waiting.next()).isGreaterThan(before);
        assertThat(reads.get()).isGreaterThan(2);
    }

    @Test
    void aThreadThatIsHeldUpAfterReadingTheClockDoesNotBlameTheClock() {
        boolean[] heldUp = {false};
        SnowflakeGenerator[] g = new SnowflakeGenerator[1];
        long[] other = new long[1];
        g[0] = new SnowflakeGenerator(() -> {
            long read = now.get();
            if (heldUp[0]) {                                    // after the reading, another thread works on for a second
                heldUp[0] = false;
                now.addAndGet(1000);
                other[0] = g[0].next();
            }
            return read;
        }, 50, 0);
        g[0].open(new WorkerWindow(7, 1, T0 - MINUTE, T0 + MINUTE, -1));
        g[0].next();
        heldUp[0] = true;
        assertThat(g[0].next()).isGreaterThan(other[0]);
    }

    @Test
    void nothingIsGivenOutAtOrAfterTheEndOfTheWindow() {
        now.set(T0 + MINUTE - 1);
        g.next();
        now.set(T0 + MINUTE);
        assertRefused(Reason.WINDOW_ENDED, g::next);
        g.window().extendTo(T0 + 2 * MINUTE);
        g.next();
    }

    @Test
    void aBatchThatWouldCrossTheEndIsRefusedWhole() {
        now.set(T0 + MINUTE - 1);
        assertRefused(Reason.WINDOW_ENDED, () -> g.next(5000));
        assertThat(g.next(3000).count()).isEqualTo(3000);
    }

    @Test
    void aClockThatJumpsFarAheadCannotLeaveTheWindow() {
        g.next();
        now.addAndGet(3_600_000);
        assertRefused(Reason.WINDOW_ENDED, g::next);
        now.addAndGet(-3_600_000);
        g.next();                                               // the wrong clock did not spoil anything: the last tick was never moved
    }

    @Test
    void theEndOfTheWindowNeverMovesBack() {
        g.window().extendTo(T0);
        assertThat(g.window().until()).isEqualTo(T0 + MINUTE);
    }

    @Test
    void withoutAWorkerNumberThereIsNoIdentifier() {
        assertRefused(Reason.NO_WORKER, () -> new SnowflakeGenerator(now::get, 50, 0).next());
    }

    @Test
    void sealingReportsTheLastUseAndNothingFollowsIt() throws Exception {
        for (int round = 0; round < 200; round++) {
            WorkerWindow w = new WorkerWindow(3, 1, 0, Long.MAX_VALUE - 1, -1);
            SnowflakeGenerator busy = new SnowflakeGenerator(System::currentTimeMillis, 1_000_000, 0);
            busy.open(w);
            AtomicLong highest = new AtomicLong();
            List<Thread> threads = new ArrayList<>();
            for (int t = 0; t < 4; t++) threads.add(Thread.ofPlatform().start(() -> {
                try {
                    while (true) highest.accumulateAndGet(millis(busy.next(100).id(99)), Math::max);
                } catch (IdRefusedException e) {
                    assertThat(e.reason()).isEqualTo(Reason.NO_WORKER);
                }
            }));
            Thread.sleep(0, 200_000);
            long last = busy.close();
            for (Thread t : threads) t.join();
            assertThat(highest.get()).isLessThanOrEqualTo(last);
        }
    }

    @Test
    void anUnusedWindowIsGivenBackWhole() {
        SnowflakeGenerator unused = new SnowflakeGenerator(now::get, 50, 0);
        unused.open(new WorkerWindow(3, 1, T0, T0 + MINUTE, -1));
        assertThat(unused.close()).isEqualTo(T0 - 1);
    }

    @Test
    void atALowRateTheLastBitsAreSpreadOverShards() {
        int[] perShard = new int[16];
        for (int i = 0; i < 16_000; i++) {
            now.addAndGet(3);
            perShard[(int) (g.next() % 16)]++;
        }
        for (int n : perShard) assertThat(n).isBetween(800, 1200);
    }

    static long[] inParallel(int threads, Callable<long[]> work) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<long[]>> parts = new ArrayList<>();
            for (int i = 0; i < threads; i++) parts.add(pool.submit(work));
            long[] all = new long[0];
            for (Future<long[]> f : parts) {
                long[] part = f.get();
                int n = all.length;
                all = Arrays.copyOf(all, n + part.length);
                System.arraycopy(part, 0, all, n, part.length);
            }
            return all;
        }
    }
}
