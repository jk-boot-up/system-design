package com.jkbootup.ratelimiter.decision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.ratelimiter.algo.*;
import com.jkbootup.ratelimiter.rules.ConfiguredRule;
import com.jkbootup.ratelimiter.rules.FailurePolicy;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ResilientLimiterTest {
    /** A shared store that can be switched off, and counts the calls that reach it. */
    static class Switchable implements RateLimiter {
        volatile boolean down;
        final AtomicInteger calls = new AtomicInteger();
        final InMemoryRateLimiter real = new InMemoryRateLimiter(Clock.systemUTC());

        public Decision tryAcquire(Rule rule, String key, long cost) {
            calls.incrementAndGet();
            if (down) throw new IllegalStateException("redis down");
            return real.tryAcquire(rule, key, cost);
        }
    }

    final Switchable shared = new Switchable();
    final InMemoryRateLimiter local = new InMemoryRateLimiter(Clock.systemUTC());
    final CircuitBreaker breaker = CircuitBreaker.of("t", CircuitBreakerConfig.custom()
            .slidingWindowSize(4).minimumNumberOfCalls(4).failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofMillis(100)).permittedNumberOfCallsInHalfOpenState(2)
            .automaticTransitionFromOpenToHalfOpenEnabled(true).build());

    final Rule api = Rule.tokenBucket("api", 100, Duration.ofSeconds(1), 30);
    final ConfiguredRule open = new ConfiguredRule(api, FailurePolicy.OPEN);
    final ConfiguredRule closed = new ConfiguredRule(Rule.slidingWindow("login", 5, Duration.ofMinutes(1)), FailurePolicy.CLOSED);

    ResilientLimiter limiter(int instances) {
        return new ResilientLimiter(shared, local, breaker, instances, new SimpleMeterRegistry());
    }

    @Test
    void healthyStoreAnswersAndIsNotDegraded() {
        Outcome o = limiter(3).decide(open, "k", 1);
        assertThat(o.degraded()).isFalse();
        assertThat(o.decision().allowed()).isTrue();
    }

    @Test
    void failOpenRulesFallBackToTheLocalShareOfTheLimit() {
        shared.down = true;
        ResilientLimiter l = limiter(3);                        // burst 30 / 3 instances = 10 locally
        int allowed = 0;
        for (int i = 0; i < 25; i++) {
            Outcome o = l.decide(open, "k", 1);
            assertThat(o.degraded()).isTrue();
            if (o.decision().allowed()) allowed++;
        }
        assertThat(allowed).isEqualTo(10);
    }

    @Test
    void failClosedRulesAreRefusedWhenTheStoreIsDown() {
        shared.down = true;
        assertThatThrownBy(() -> limiter(1).decide(closed, "k", 1)).isInstanceOf(StoreUnavailableException.class);
    }

    @Test
    void theBreakerOpensAndStopsCallingTheStoreThenRecovers() throws Exception {
        shared.down = true;
        ResilientLimiter l = limiter(1);
        for (int i = 0; i < 4; i++) l.decide(open, "k" + i, 1);   // fills the window with failures
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int callsWhenOpened = shared.calls.get();
        for (int i = 0; i < 50; i++) assertThat(l.decide(open, "k", 1).degraded()).isTrue();
        assertThat(shared.calls.get()).isEqualTo(callsWhenOpened);   // no traffic to a dead store

        shared.down = false;
        Thread.sleep(250);                                            // open duration passes: half-open probes
        Outcome o = null;
        for (int i = 0; i < 5; i++) o = l.decide(open, "probe" + i, 1);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(o.degraded()).isFalse();
    }

    @Test
    void aCallerMistakeIsNotAStoreFailure() {
        assertThatThrownBy(() -> limiter(1).decide(open, "k", 31)).isInstanceOf(IllegalArgumentException.class);
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
        assertThat(shared.calls.get()).isZero();
    }

    @Test
    void theLocalShareNeverRoundsDownToNothing() {
        Rule scaled = limiter(1000).scaled(api);
        assertThat(scaled.limit()).isEqualTo(1);
        assertThat(scaled.burst()).isEqualTo(1);
    }

    @Test
    void aWeightedCostIsClampedToWhatTheLocalShareCanHold() {
        shared.down = true;
        Outcome o = limiter(10).decide(open, "k", 30);           // local burst is 3: the request is limited, not an error
        assertThat(o.degraded()).isTrue();
    }
}
