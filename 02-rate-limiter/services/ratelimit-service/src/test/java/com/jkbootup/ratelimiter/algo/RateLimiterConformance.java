package com.jkbootup.ratelimiter.algo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** One behaviour specification, run against the in-memory reference and against the Redis scripts. */
abstract class RateLimiterConformance {
    /** Controllable time shared with the implementation under test. */
    protected final AtomicLong nowMs = new AtomicLong(10_000_000L);   // a multiple of 1000: windows start aligned

    protected abstract RateLimiter limiter();

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private void advance(long ms) {
        nowMs.addAndGet(ms);
    }

    // ---- token bucket: 10 per second, burst 5 ----
    private final Rule bucket = Rule.tokenBucket("api", 10, Duration.ofSeconds(1), 5);

    @Test
    void tokenBucketAllowsTheBurstThenDeniesWithTheTimeToTheNextToken() {
        String k = key();
        for (int expectedRemaining = 4; expectedRemaining >= 0; expectedRemaining--) {
            Decision d = limiter().tryAcquire(bucket, k, 1);
            assertThat(d.allowed()).isTrue();
            assertThat(d.remaining()).isEqualTo(expectedRemaining);
            assertThat(d.retryAfter()).isZero();
        }
        Decision denied = limiter().tryAcquire(bucket, k, 1);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.remaining()).isZero();
        assertThat(denied.retryAfter()).isEqualTo(Duration.ofMillis(100));
        assertThat(denied.limit()).isEqualTo(10);
    }

    @Test
    void tokenBucketRefillsContinuously() {
        String k = key();
        for (int i = 0; i < 5; i++) limiter().tryAcquire(bucket, k, 1);
        advance(50);
        Decision early = limiter().tryAcquire(bucket, k, 1);
        assertThat(early.allowed()).isFalse();
        assertThat(early.retryAfter()).isEqualTo(Duration.ofMillis(50));
        advance(50);
        assertThat(limiter().tryAcquire(bucket, k, 1).allowed()).isTrue();
    }

    @Test
    void tokenBucketNeverHoldsMoreThanItsCapacityHoweverLongItRests() {
        String k = key();
        limiter().tryAcquire(bucket, k, 1);
        advance(3_600_000L);
        int allowed = 0;
        for (int i = 0; i < 20; i++) if (limiter().tryAcquire(bucket, k, 1).allowed()) allowed++;
        assertThat(allowed).isEqualTo(5);
    }

    @Test
    void weightedRequestsTakeSeveralTokens() {
        String k = key();
        Decision first = limiter().tryAcquire(bucket, k, 3);
        assertThat(first.allowed()).isTrue();
        assertThat(first.remaining()).isEqualTo(2);
        Decision second = limiter().tryAcquire(bucket, k, 3);
        assertThat(second.allowed()).isFalse();
        assertThat(second.retryAfter()).isEqualTo(Duration.ofMillis(100));   // one more token needed
        assertThat(limiter().tryAcquire(bucket, k, 2).allowed()).isTrue();    // a smaller request still fits
    }

    @Test
    void aDeniedRequestTakesNothing() {
        String k = key();
        for (int i = 0; i < 5; i++) limiter().tryAcquire(bucket, k, 1);
        for (int i = 0; i < 50; i++) limiter().tryAcquire(bucket, k, 1);      // hammering while empty
        advance(100);
        assertThat(limiter().tryAcquire(bucket, k, 1).allowed()).isTrue();    // exactly one token came back
    }

    @Test
    void resetAfterIsTheTimeToFullyRecover() {
        String k = key();
        Decision d = limiter().tryAcquire(bucket, k, 5);
        assertThat(d.resetAfter()).isEqualTo(Duration.ofMillis(500));
    }

    @Test
    void keysAndRulesAreIndependent() {
        String a = key(), b = key();
        for (int i = 0; i < 5; i++) limiter().tryAcquire(bucket, a, 1);
        assertThat(limiter().tryAcquire(bucket, a, 1).allowed()).isFalse();
        assertThat(limiter().tryAcquire(bucket, b, 1).allowed()).isTrue();
        assertThat(limiter().tryAcquire(Rule.tokenBucket("other", 10, Duration.ofSeconds(1), 5), a, 1).allowed()).isTrue();
    }

    @Test
    void aClockThatMovesBackwardsDoesNotDestroyTokens() {
        String k = key();
        for (int i = 0; i < 5; i++) limiter().tryAcquire(bucket, k, 1);
        advance(-5_000);
        assertThat(limiter().tryAcquire(bucket, k, 1).allowed()).isFalse();
        advance(5_100);
        assertThat(limiter().tryAcquire(bucket, k, 1).allowed()).isTrue();
    }

    @Test
    void costsOutsideTheValidRangeAreRejected() {
        assertThatThrownBy(() -> limiter().tryAcquire(bucket, key(), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter().tryAcquire(bucket, key(), 6)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parallelCallersOnOneKeyNeverTakeMoreThanTheBurst() throws Exception {
        Rule rule = Rule.tokenBucket("race", 1, Duration.ofHours(1), 50);
        String k = key();
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch go = new CountDownLatch(1);
        var results = new java.util.ArrayList<Future<Boolean>>();
        for (int i = 0; i < 200; i++) results.add(pool.submit(() -> { go.await(); return limiter().tryAcquire(rule, k, 1).allowed(); }));
        go.countDown();
        int allowed = 0;
        for (var f : results) if (f.get(30, TimeUnit.SECONDS)) allowed++;
        pool.shutdown();
        assertThat(allowed).isEqualTo(50);
    }

    // ---- sliding-window counter: 10 per second ----
    private final Rule window = Rule.slidingWindow("login", 10, Duration.ofSeconds(1));

    @Test
    void slidingWindowAllowsTheLimitThenDeniesUntilTheWindowEnds() {
        String k = key();
        for (int i = 0; i < 10; i++) assertThat(limiter().tryAcquire(window, k, 1).allowed()).isTrue();
        Decision denied = limiter().tryAcquire(window, k, 1);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.remaining()).isZero();
        assertThat(denied.retryAfter()).isEqualTo(Duration.ofMillis(1000));
    }

    @Test
    void slidingWindowWeighsThePreviousWindowByItsOverlap() {
        String k = key();
        for (int i = 0; i < 10; i++) limiter().tryAcquire(window, k, 1);
        advance(1000);                                                          // next window, 0 % in: previous counts fully
        assertThat(limiter().tryAcquire(window, k, 1).allowed()).isFalse();
        advance(500);                                                           // 50 % in: previous counts half = 5
        int allowed = 0;
        for (int i = 0; i < 10; i++) if (limiter().tryAcquire(window, k, 1).allowed()) allowed++;
        assertThat(allowed).isEqualTo(5);
    }

    @Test
    void slidingWindowForgetsEverythingAfterTwoIdleWindows() {
        String k = key();
        for (int i = 0; i < 10; i++) limiter().tryAcquire(window, k, 1);
        advance(2_500);
        int allowed = 0;
        for (int i = 0; i < 12; i++) if (limiter().tryAcquire(window, k, 1).allowed()) allowed++;
        assertThat(allowed).isEqualTo(10);
    }

    @Test
    void slidingWindowRemainingCountsDown() {
        String k = key();
        assertThat(limiter().tryAcquire(window, k, 1).remaining()).isEqualTo(9);
        assertThat(limiter().tryAcquire(window, k, 4).remaining()).isEqualTo(5);
    }

    @Test
    void parallelCallersNeverExceedTheSlidingLimit() throws Exception {
        String k = key();
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch go = new CountDownLatch(1);
        var results = new java.util.ArrayList<Future<Boolean>>();
        for (int i = 0; i < 200; i++) results.add(pool.submit(() -> { go.await(); return limiter().tryAcquire(window, k, 1).allowed(); }));
        go.countDown();
        int allowed = 0;
        for (var f : results) if (f.get(30, TimeUnit.SECONDS)) allowed++;
        pool.shutdown();
        assertThat(allowed).isEqualTo(10);
    }
}
