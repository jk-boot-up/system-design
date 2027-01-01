package com.jkbootup.cache.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CacheStoreTest {
    private final AtomicLong now = new AtomicLong(5_000), wall = new AtomicLong(1_000_000);
    private final CacheStore store = store(1 << 20);

    private CacheStore store(long capacity) {
        return new CacheStore(capacity, 4, EvictionPolicy.Kind.TINY_LFU, now::get, wall::get);
    }

    private static byte[] b(String s) {
        return s.getBytes();
    }

    @Test
    void aValueIsGoneInTheMillisecondInWhichItExpires() {
        store.put("k", b("v"), 100);
        now.addAndGet(99);
        assertThat(store.get("k").remainingMillis()).isEqualTo(1);
        now.addAndGet(1);
        assertThat(store.get("k")).isNull();
    }

    @Test
    void theWheelGivesMemoryBackThoughNobodyAsks() {
        SplittableRandom random = new SplittableRandom(5);
        for (int i = 0; i < 1000; i++) store.put("k" + i, b("v"), 1 + random.nextInt(600_000));      // more than two rounds of the wheel
        long end = now.get() + 600_000 + 2 * TimerWheel.TICK_MILLIS;
        int last = store.size();
        while (now.get() < end) {
            now.addAndGet(250);
            store.tick();
            assertThat(store.size()).isLessThanOrEqualTo(last);
            last = store.size();
        }
        assertThat(store.size()).isZero();
        assertThat(store.bytes()).isZero();
        assertThat(store.stats.expirations.sum()).isEqualTo(1000);
    }

    @Test
    void theWheelCatchesUpAfterALongPause() {
        store.put("short", b("v"), 1000);
        store.put("long", b("v"), 10_000_000);
        now.addAndGet(5_000_000);                    // the process was frozen
        store.tick();
        assertThat(store.size()).isEqualTo(1);
        assertThat(store.get("long")).isNotNull();
    }

    @Test
    void oneCallerLoadsTheOthersWait() {
        CacheStore.Lookup leader = store.getOrLease("k", 2000), other = store.getOrLease("k", 2000);
        assertThat(leader.token()).isPositive();
        assertThat(other.token()).isZero();
        assertThat(store.putWithLease("k", leader.token(), b("v"), 1000)).isPositive();
        assertThat(store.getOrLease("k", 2000).value().bytes()).isEqualTo(b("v"));
    }

    @Test
    void theLeaseOfALoaderThatDiedGoesToTheNext() {
        long dead = store.getOrLease("k", 2000).token();
        now.addAndGet(2000);
        long next = store.getOrLease("k", 2000).token();
        assertThat(next).isPositive().isNotEqualTo(dead);
        assertThat(store.putWithLease("k", dead, b("late"), 1000)).isZero();
        assertThat(store.putWithLease("k", next, b("v"), 1000)).isPositive();
    }

    @Test
    void aDeleteDuringALoadMakesTheLoadedValueWorthless() {
        long token = store.getOrLease("k", 2000).token();      // reads the old row...
        store.delete("k");                                      // ...while a writer commits a new one and deletes
        assertThat(store.putWithLease("k", token, b("old"), 1000)).isZero();
        assertThat(store.get("k")).isNull();
        assertThat(store.stats.leaseRefusals.sum()).isEqualTo(1);
    }

    @Test
    void copiesThatArriveLateTwiceOrInAnotherOrderDoNoHarm() {
        assertThat(store.putCopy("k", b("new"), 1000, 20)).isTrue();
        assertThat(store.putCopy("k", b("old"), 1000, 10)).isFalse();
        assertThat(store.putCopy("k", b("new"), 1000, 20)).isFalse();
        assertThat(store.get("k").bytes()).isEqualTo(b("new"));
    }

    @Test
    void anOldCopyCannotBringADeletedKeyBack() {
        store.putCopy("k", b("v"), 1000, 10);
        store.deleteCopy("k", 20);
        assertThat(store.putCopy("k", b("v"), 1000, 10)).isFalse();
        assertThat(store.putCopy("k", b("newer"), 1000, 30)).isTrue();
        store.deleteCopy("k", 25);                              // a delete that is older than the value
        assertThat(store.get("k").bytes()).isEqualTo(b("newer"));
    }

    @Test
    void aNewOwnerWithASlowClockStillWritesNewerVersions() {
        store.putCopy("k", b("v"), 1000, 9_000_000);           // the old owner's clock was far ahead of ours
        assertThat(store.put("k", b("w"), 1000)).isGreaterThan(9_000_000);
        assertThat(store.get("k").bytes()).isEqualTo(b("w"));
    }

    @Test
    void behavesLikeAPlainMapWhenThereIsRoom() {
        SplittableRandom random = new SplittableRandom(9);
        Map<String, String> model = new HashMap<>();
        CacheStore big = store(64 << 20);
        for (int i = 0; i < 100_000; i++) {
            String key = "k" + random.nextInt(500);
            switch (random.nextInt(4)) {
                case 0 -> {
                    big.put(key, b("v" + i), 0);
                    model.put(key, "v" + i);
                }
                case 1 -> assertThat(big.delete(key).existed()).isEqualTo(model.remove(key) != null);
                default -> {
                    CacheStore.Value v = big.get(key);
                    assertThat(v == null ? null : new String(v.bytes())).isEqualTo(model.get(key));
                }
            }
        }
        assertThat(big.size()).isEqualTo(model.size());
    }

    @Test
    void manyThreadsNeverBreakTheLimitNorSeeVersionsGoBack() throws Exception {
        CacheStore shared = CacheStore.create(256 * 1024, 4, "TINY_LFU");
        AtomicBoolean stop = new AtomicBoolean();
        AtomicLong tooMuch = new AtomicLong(), backwards = new AtomicLong();
        Thread[] workers = new Thread[8];
        for (int t = 0; t < workers.length; t++) {
            SplittableRandom random = new SplittableRandom(t);
            workers[t] = Thread.ofPlatform().start(() -> {
                Map<String, Long> seen = new HashMap<>();
                for (int i = 0; i < 60_000; i++) {
                    String key = "k" + random.nextInt(2000);
                    int what = random.nextInt(10);
                    if (what < 3) shared.put(key, new byte[random.nextInt(500)], 1 + random.nextInt(50));
                    else if (what == 3) shared.delete(key);
                    else {
                        CacheStore.Value v = shared.get(key);
                        if (v != null && v.version() < seen.getOrDefault(key, 0L)) backwards.incrementAndGet();
                        if (v != null) seen.put(key, v.version());
                    }
                }
            });
        }
        Thread watcher = Thread.ofPlatform().start(() -> {
            while (!stop.get()) {
                if (shared.bytes() > 256 * 1024) tooMuch.incrementAndGet();
                shared.tick();
            }
        });
        for (Thread w : workers) w.join();
        stop.set(true);
        watcher.join();
        assertThat(tooMuch).hasValue(0);
        assertThat(backwards).hasValue(0);
        assertThat(shared.stats.evictions.sum()).isPositive();
    }

    @Test
    void ofManyCallersAtTheSameMomentExactlyOneGetsTheLease() throws Exception {
        for (int round = 0; round < 50; round++) {
            String key = "k" + round;
            Set<Long> tokens = java.util.Collections.synchronizedSet(new HashSet<>());
            Thread[] callers = new Thread[16];
            for (int i = 0; i < callers.length; i++) callers[i] = Thread.ofVirtual().start(() -> {
                long token = store.getOrLease(key, 2000).token();
                if (token != 0) tokens.add(token);
            });
            for (Thread c : callers) c.join();
            assertThat(tokens).hasSize(1);
        }
    }
}
