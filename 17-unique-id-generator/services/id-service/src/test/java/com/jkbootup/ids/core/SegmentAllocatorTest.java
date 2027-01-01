package com.jkbootup.ids.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.ids.core.IdRefusedException.Reason;
import com.jkbootup.ids.core.SegmentAllocator.UnknownTagException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SegmentAllocatorTest {
    /** The database: one counter. Shared by all allocators of a test, as by all nodes. */
    static final class Counter implements RangeSource {
        final AtomicLong next = new AtomicLong(1);
        final List<Long> sizes = new ArrayList<>();
        volatile boolean down;

        @Override
        public synchronized IdRange reserve(String tag, long size) {
            if (down) throw new IllegalStateException("connection refused");
            sizes.add(size);
            long from = next.getAndAdd(size);
            return new IdRange(from, from + size);
        }
    }

    final Counter db = new Counter();
    final AtomicLong now = new AtomicLong(1_000_000);

    SegmentAllocator allocator(Executor executor) {
        return new SegmentAllocator("orders", db, executor, now::get, 100, 1600, 10_000, 200);
    }

    @Test
    void numbersOfOneNodeAreDenseAndStartAtTheBeginning() {
        SegmentAllocator a = allocator(Runnable::run);
        for (long expected = 1; expected <= 1000; expected++) assertThat(a.next()).isEqualTo(expected);
    }

    @Test
    void twoNodesShareTheSeriesWithoutADuplicateButNotInOrderOfTime() {
        SegmentAllocator a = allocator(Runnable::run), b = allocator(Runnable::run);
        assertThat(a.next()).isEqualTo(1);
        assertThat(b.next()).isEqualTo(101);
        assertThat(a.next()).isEqualTo(2);                      // later than 101, and smaller
    }

    @Test
    void manyThreadsOnTwoNodesGetDifferentNumbers() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            SegmentAllocator a = allocator(executor), b = allocator(executor);
            AtomicLong turn = new AtomicLong();
            long[] all = SnowflakeGeneratorTest.inParallel(8, () -> (turn.getAndIncrement() % 2 == 0 ? a : b).next(20_000));
            assertThat(Arrays.stream(all).distinct().count()).isEqualTo(160_000);
        }
    }

    @Test
    void theNextRangeIsFetchedBeforeTheCurrentOneIsEmpty() {
        SegmentAllocator a = allocator(Runnable::run);
        a.next(79);
        assertThat(db.sizes).hasSize(1);
        a.next(1);
        a.next(1);
        assertThat(db.sizes).hasSize(2);
        assertThat(a.remaining()).isEqualTo(19 + 100);
    }

    @Test
    void aShortOutageIsInvisibleWhileTheSpareRangeLasts() {
        SegmentAllocator a = allocator(Runnable::run);
        a.next(90);
        db.down = true;
        assertThat(a.next(110)).startsWith(91).endsWith(200);
        assertThatThrownBy(a::next).isInstanceOfSatisfying(IdRefusedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NO_RANGE));
        db.down = false;
        assertThat(a.next()).isEqualTo(201);
    }

    @Test
    void aSlowAnswerIsNotLostItServesALaterCaller() throws Exception {
        CountDownLatch slow = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            RangeSource late = (tag, size) -> {
                try {
                    slow.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return db.reserve(tag, size);
            };
            SegmentAllocator a = new SegmentAllocator("orders", late, executor, now::get, 100, 1600, 10_000, 20);
            assertThatThrownBy(a::next).isInstanceOf(IdRefusedException.class);
            slow.countDown();
            Thread.sleep(50);
            assertThat(a.next()).isEqualTo(1);
            assertThat(db.sizes).hasSize(1);
        }
    }

    @Test
    void theRangeGrowsUnderLoadAndShrinksWhenItIsQuiet() {
        SegmentAllocator a = allocator(Runnable::run);
        for (int i = 0; i < 20; i++) a.next(1600);              // the clock stands still: every range is used up "at once"
        assertThat(a.step()).isEqualTo(1600);
        for (int i = 0; i < 40; i++) {
            now.addAndGet(60_000);
            a.next(1600);
        }
        assertThat(a.step()).isLessThan(1600);
    }

    @Test
    void aProcessThatDiesLeavesAGapAndNoDuplicate() {
        SegmentAllocator dies = allocator(Runnable::run);
        dies.next(30);
        SegmentAllocator restarted = allocator(Runnable::run);
        assertThat(restarted.next()).isEqualTo(101);            // 31 to 100 are never used
    }

    @Test
    void anUnknownSeriesIsReportedAsSuch() {
        SegmentAllocator a = new SegmentAllocator("ordres", (t, s) -> { throw new UnknownTagException(t); }, Runnable::run, now::get, 100, 1600, 10_000, 200);
        assertThatThrownBy(a::next).isInstanceOf(UnknownTagException.class).hasMessageContaining("ordres");
    }
}
