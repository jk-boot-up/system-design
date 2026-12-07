package com.jkbootup.ratelimiter.decision;

import com.jkbootup.ratelimiter.algo.Algorithm;
import com.jkbootup.ratelimiter.algo.InMemoryRateLimiter;
import com.jkbootup.ratelimiter.algo.RateLimiter;
import com.jkbootup.ratelimiter.algo.Rule;
import com.jkbootup.ratelimiter.rules.ConfiguredRule;
import com.jkbootup.ratelimiter.rules.FailurePolicy;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared-store limiter behind a circuit breaker. When the store cannot answer, a fail-open rule is answered by a local limiter
 * enforcing {@code limit / instances}; a fail-closed rule is refused. Callers' mistakes (bad cost) are not store failures.
 */
public final class ResilientLimiter {
    private static final Logger log = LoggerFactory.getLogger(ResilientLimiter.class);

    private final RateLimiter shared;
    private final InMemoryRateLimiter local;
    private final CircuitBreaker breaker;
    private final int instances;
    private final MeterRegistry metrics;

    public ResilientLimiter(RateLimiter shared, InMemoryRateLimiter local, CircuitBreaker breaker, int instances, MeterRegistry metrics) {
        this.shared = shared;
        this.local = local;
        this.breaker = breaker;
        this.instances = instances;
        this.metrics = metrics;
    }

    public Outcome decide(ConfiguredRule configured, String key, long cost) {
        Rule rule = configured.rule();
        if (cost < 1 || cost > rule.maxCost()) throw new IllegalArgumentException("cost must be between 1 and " + rule.maxCost());
        try {
            var decision = breaker.executeSupplier(() -> shared.tryAcquire(rule, key, cost));
            count(rule, decision.allowed() ? "allowed" : "denied");
            return new Outcome(decision, false);
        } catch (RuntimeException e) {
            log.debug("shared store unavailable for rule {}: {}", rule.id(), e.toString());
            if (configured.failurePolicy() == FailurePolicy.CLOSED) {
                count(rule, "refused");
                throw new StoreUnavailableException(e);
            }
            Rule scaled = scaled(rule);
            var decision = local.tryAcquire(scaled, key, Math.min(cost, scaled.maxCost()));
            count(rule, decision.allowed() ? "fallback_allowed" : "fallback_denied");
            return new Outcome(decision, true);
        }
    }

    /** This instance's share of the rule. */
    Rule scaled(Rule rule) {
        long limit = Math.max(1, ceilDiv(rule.limit(), instances));
        long burst = Math.max(1, ceilDiv(rule.burst(), instances));
        return new Rule(rule.id(), rule.algorithm(), limit, rule.period(), rule.algorithm() == Algorithm.TOKEN_BUCKET ? burst : limit);
    }

    private static long ceilDiv(long a, long b) {
        return (a + b - 1) / b;
    }

    private void count(Rule rule, String outcome) {
        metrics.counter("ratelimit.decisions", "rule", rule.id(), "outcome", outcome).increment();
    }
}
