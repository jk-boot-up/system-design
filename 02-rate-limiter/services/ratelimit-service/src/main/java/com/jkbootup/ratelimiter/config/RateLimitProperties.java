package com.jkbootup.ratelimiter.config;

import com.jkbootup.ratelimiter.algo.Algorithm;
import com.jkbootup.ratelimiter.rules.FailurePolicy;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code fallbackInstances}: how many service instances share a rule when Redis is unreachable; each enforces
 * {@code limit / fallbackInstances} locally so the sum stays near the real limit.
 */
@ConfigurationProperties("ratelimit")
public record RateLimitProperties(List<RuleProperties> rules, int fallbackInstances, Breaker breaker) {
    public RateLimitProperties {
        rules = rules == null ? List.of() : List.copyOf(rules);
        if (fallbackInstances < 1) throw new IllegalArgumentException("ratelimit.fallback-instances must be at least 1");
    }

    public record RuleProperties(String id, Algorithm algorithm, long limit, Duration period, Long burst, FailurePolicy failurePolicy) {}

    public record Breaker(int failureRateThreshold, int slidingWindowSize, int minimumCalls, Duration openDuration) {}
}
