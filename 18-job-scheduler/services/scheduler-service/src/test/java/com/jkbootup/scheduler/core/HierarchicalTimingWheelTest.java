package com.jkbootup.scheduler.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HierarchicalTimingWheelTest {
    @Test
    void neverEarlyAndAtMostOneTickLate() {
        var w = new HierarchicalTimingWheel<String>(10, 4, 1_000);
        w.schedule(1_234, "a");
        List<String> out = new ArrayList<>();
        w.advanceTo(1_239, out::add);
        assertThat(out).isEmpty();
        w.advanceTo(1_240, out::add);
        assertThat(out).containsExactly("a");
        assertThat(w.size()).isZero();
    }

    @Test
    void aDeadlineInThePastFiresAtTheNextTick() {
        var w = new HierarchicalTimingWheel<String>(10, 4, 5_000);
        w.schedule(1, "late");
        List<String> out = new ArrayList<>();
        w.advanceTo(5_010, out::add);
        assertThat(out).containsExactly("late");
    }

    @Test
    void aTimerMovesDownTheLevels() {
        var w = new HierarchicalTimingWheel<String>(1, 3, 0);
        w.schedule(4_096 + 3 * 64 + 5, "x");                          // digits 1, 3, 5
        assertThat(w.levelSizes()).containsExactly(0, 0, 1, 0);
        w.advanceTo(4_096, s -> { });
        assertThat(w.levelSizes()).containsExactly(0, 1, 0, 0);
        w.advanceTo(4_096 + 192, s -> { });
        assertThat(w.levelSizes()).containsExactly(1, 0, 0, 0);
        assertThat(w.advanceTo(4_096 + 197, s -> { })).isEqualTo(1);
    }

    @Test
    void cancelledTimersDoNotFireAndCannotBeCancelledTwice() {
        var w = new HierarchicalTimingWheel<Integer>(1, 2, 0);
        var t = w.schedule(100, 1);
        w.schedule(100, 2);
        assertThat(w.cancel(t)).isTrue();
        assertThat(w.cancel(t)).isFalse();
        List<Integer> out = new ArrayList<>();
        w.advanceTo(200, out::add);
        assertThat(out).containsExactly(2);
    }

    @Test
    void timersBeyondTheTopLevelWaitInTheOverflowList() {
        var w = new HierarchicalTimingWheel<Integer>(1, 1, 0);         // one level: 64 ticks
        for (int i = 1; i <= 1_000; i++) w.schedule(i, i);
        List<Integer> out = new ArrayList<>();
        for (int now = 0; now <= 1_000; now++) { w.advanceTo(now, out::add); assertThat(out).hasSize(now); }
        assertThat(out).isSorted();
    }

    @Test
    void aTimerSetWhileFiringIsNotLost() {
        var w = new HierarchicalTimingWheel<Integer>(1, 3, 0);
        List<Integer> out = new ArrayList<>();
        w.schedule(1, 0);
        w.advanceTo(10_000, n -> { out.add(n); if (n < 50) w.schedule((n + 1) * 100L, n + 1); });
        assertThat(out).hasSize(51).isSorted();
    }

    /** Random inserts, cancels and jumps of time, next to a plain map that is searched in full. */
    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6})
    void agreesWithAPlainMap(long seed) {
        Random r = new Random(seed);
        int levels = 1 + r.nextInt(4), tick = 1 + r.nextInt(10);
        long now = r.nextInt(1 << 20);
        var w = new HierarchicalTimingWheel<Integer>(tick, levels, now);
        Map<Integer, Long> model = new HashMap<>();
        Map<Integer, HierarchicalTimingWheel.Timer<Integer>> handles = new HashMap<>();
        for (int i = 0; i < 20_000; i++) {
            int what = r.nextInt(10);
            if (what < 6) {
                long at = now + 1 + (long) Math.pow(10, r.nextDouble() * 7);
                model.put(i, Math.ceilDiv(at, tick));
                handles.put(i, w.schedule(at, i));
            } else if (what < 8 && !model.isEmpty()) {
                int victim = r.nextInt(i);
                if (model.remove(victim) != null) assertThat(w.cancel(handles.get(victim))).isTrue();
            } else {
                now += r.nextInt(50) == 0 ? r.nextInt(5_000_000) : r.nextInt(500);
                long current = Math.floorDiv(now, tick);
                List<Integer> fired = new ArrayList<>();
                w.advanceTo(now, fired::add);
                List<Integer> expected = model.entrySet().stream().filter(e -> e.getValue() <= current).map(Map.Entry::getKey).toList();
                assertThat(fired).containsExactlyInAnyOrderElementsOf(expected);
                assertThat(fired.stream().map(model::get).toList()).isSorted();
                expected.forEach(model::remove);
            }
            assertThat(w.size()).isEqualTo(model.size());
        }
        int sum = 0;
        for (int s : w.levelSizes()) sum += s;
        assertThat(sum).isEqualTo(w.size());
    }
}
