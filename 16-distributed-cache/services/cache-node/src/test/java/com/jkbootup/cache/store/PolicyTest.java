package com.jkbootup.cache.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.cache.ring.Hashing;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PolicyTest {
    private final AtomicLong now = new AtomicLong();
    private long version;

    private Segment segment(EvictionPolicy.Kind kind, long capacity) {
        return new Segment(kind.create(capacity, (int) capacity), now::get, new StoreStats());
    }

    private void write(Segment s, String key, int weight) {
        s.write(key, Hashing.hash64(key), new byte[0], 0, ++version, weight);
    }

    @Test
    void lruThrowsOutTheLongestUnused() {
        Segment s = segment(EvictionPolicy.Kind.LRU, 3);
        for (String k : new String[]{"a", "b", "c"}) write(s, k, 1);
        s.read("a");
        write(s, "d", 1);
        assertThat(s.keys()).containsExactlyInAnyOrder("a", "c", "d");
    }

    @Test
    void fifoDoesNotCareAboutUse() {
        Segment s = segment(EvictionPolicy.Kind.FIFO, 3);
        for (String k : new String[]{"a", "b", "c"}) write(s, k, 1);
        s.read("a");
        write(s, "d", 1);
        assertThat(s.keys()).containsExactlyInAnyOrder("b", "c", "d");
    }

    @Test
    void sieveSparesTheMarkedAndTakesTheUnmarked() {
        Segment s = segment(EvictionPolicy.Kind.SIEVE, 3);
        for (String k : new String[]{"a", "b", "c"}) write(s, k, 1);
        s.read("a");
        write(s, "d", 1);
        assertThat(s.keys()).containsExactlyInAnyOrder("a", "c", "d");
        write(s, "e", 1);                         // the hand goes on from where it stopped, so a is not looked at again
        assertThat(s.keys()).containsExactlyInAnyOrder("a", "d", "e");
    }

    @Test
    void aScanWashesLruOutButNotTinyLfu() {
        for (EvictionPolicy.Kind kind : new EvictionPolicy.Kind[]{EvictionPolicy.Kind.LRU, EvictionPolicy.Kind.TINY_LFU}) {
            Segment s = segment(kind, 1000);
            for (int round = 0; round < 5; round++)
                for (int i = 0; i < 800; i++) if (s.read("popular" + i) == null) write(s, "popular" + i, 1);
            for (int i = 0; i < 5000; i++) write(s, "scan" + i, 1);
            long left = s.keys().stream().filter(k -> k.startsWith("popular")).count();
            if (kind == EvictionPolicy.Kind.LRU) assertThat(left).isZero();
            else assertThat(left).isGreaterThan(780);
        }
    }

    @Test
    void theSketchNeverUnderestimatesAndForgetsHalfInTime() {
        FrequencySketch sketch = new FrequencySketch(1024);
        long popular = Hashing.hash64("popular");
        for (int i = 0; i < 9; i++) sketch.increment(popular);
        assertThat(sketch.estimate(popular)).isGreaterThanOrEqualTo(9);
        for (int i = 0; i < 100; i++) sketch.increment(popular);
        assertThat(sketch.estimate(popular)).isEqualTo(15);
        int before = 15;
        for (int i = 0; i < 40_000 && before == 15; i++) {
            sketch.increment(Hashing.hash64("noise" + i));
            before = sketch.estimate(popular);
        }
        assertThat(before).isBetween(7, 9);
    }

    @ParameterizedTest
    @EnumSource
    void theLimitHoldsAfterEveryStepAndTheBooksBalance(EvictionPolicy.Kind kind) {
        SplittableRandom random = new SplittableRandom(11);
        Segment s = segment(kind, 10_000);
        for (int i = 0; i < 50_000; i++) {
            String key = "k" + random.nextInt(400);
            switch (random.nextInt(10)) {
                case 0 -> s.delete(key, ++version);
                case 1, 2, 3 -> write(s, key, 1 + random.nextInt(300));
                case 4 -> {
                    now.addAndGet(random.nextInt(200));
                    s.write(key, Hashing.hash64(key), new byte[0], 1 + random.nextInt(5000), ++version, 1 + random.nextInt(300));
                }
                case 5 -> s.tick();
                default -> s.read(key);
            }
            assertThat(s.bytes()).isBetween(0L, 10_000L);
        }
        s.clear();
        assertThat(s.bytes()).isZero();
        assertThat(s.size()).isZero();
        write(s, "after", 10);                    // the lists are still in order
        assertThat(s.read("after")).isNotNull();
    }

    @Test
    void onASteadyTraceTinyLfuBeatsLruByEightPoints() {
        int[] trace = EvictionBench.steady(0.99);
        double lru = EvictionBench.hitRatio(trace, EvictionPolicy.Kind.LRU, 1000);
        double lfu = EvictionBench.hitRatio(trace, EvictionPolicy.Kind.TINY_LFU, 1000);
        assertThat(lfu - lru).isGreaterThan(0.08);
        assertThat(lfu).isLessThan(EvictionBench.oracle(trace, 1000));
    }
}
