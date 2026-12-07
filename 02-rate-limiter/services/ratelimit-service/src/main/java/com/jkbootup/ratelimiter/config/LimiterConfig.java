package com.jkbootup.ratelimiter.config;

import com.jkbootup.ratelimiter.algo.InMemoryRateLimiter;
import com.jkbootup.ratelimiter.algo.RateLimiter;
import com.jkbootup.ratelimiter.algo.RedisRateLimiter;
import com.jkbootup.ratelimiter.decision.ResilientLimiter;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
class LimiterConfig {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    InMemoryRateLimiter localLimiter(Clock clock) {
        return new InMemoryRateLimiter(clock);
    }

    @Bean
    RateLimiter sharedLimiter(StringRedisTemplate redis) {
        return new RedisRateLimiter(redis);
    }

    @Bean
    CircuitBreaker redisBreaker(RateLimitProperties props, MeterRegistry metrics) {
        var b = props.breaker();
        CircuitBreaker cb = CircuitBreaker.of("redis", CircuitBreakerConfig.custom()
                .failureRateThreshold(b.failureRateThreshold())
                .slidingWindowSize(b.slidingWindowSize())
                .minimumNumberOfCalls(b.minimumCalls())
                .waitDurationInOpenState(b.openDuration())
                .permittedNumberOfCallsInHalfOpenState(3)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build());
        metrics.gauge("ratelimit.breaker.open", cb, c -> c.getState() == CircuitBreaker.State.CLOSED ? 0 : 1);
        return cb;
    }

    @Bean
    ResilientLimiter resilientLimiter(RateLimiter sharedLimiter, InMemoryRateLimiter local, CircuitBreaker redisBreaker,
                                      RateLimitProperties props, MeterRegistry metrics) {
        return new ResilientLimiter(sharedLimiter, local, redisBreaker, props.fallbackInstances(), metrics);
    }


    /**
     * Opens the Redis connection and loads both scripts before the pod reports ready, so the first real decisions do not spend
     * the 50 ms budget on connecting and script loading (which would be answered by the degraded fallback). A failure is only
     * logged: a pod must still start when Redis is down (fail-open rules keep working locally).
     */
    @Bean
    org.springframework.boot.ApplicationRunner redisWarmUp(RateLimiter sharedLimiter) {
        return args -> {
            try {
                for (int i = 0; i < 3; i++) {
                    sharedLimiter.tryAcquire(com.jkbootup.ratelimiter.algo.Rule.tokenBucket("warmup", 1, java.time.Duration.ofSeconds(1), 1), "warmup", 1);
                    sharedLimiter.tryAcquire(com.jkbootup.ratelimiter.algo.Rule.slidingWindow("warmup", 1, java.time.Duration.ofSeconds(1)), "warmup", 1);
                }
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(LimiterConfig.class).warn("Redis warm-up failed; starting anyway: {}", e.toString());
            }
        };
    }
    @Bean
    LocalStateSweeper sweeper(InMemoryRateLimiter local) {
        return new LocalStateSweeper(local);
    }

    static class LocalStateSweeper {
        private final InMemoryRateLimiter local;

        LocalStateSweeper(InMemoryRateLimiter local) {
            this.local = local;
        }

        @Scheduled(fixedDelayString = "PT1M")
        void sweep() {
            local.evictIdle();
        }
    }
}
