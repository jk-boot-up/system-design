package com.jkbootup.ratelimiter.algo;

import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/** One atomic Lua call per decision. Time comes from Redis {@code TIME} unless a test passes {@code nowMs}. */
public final class RedisRateLimiter implements RateLimiter {
    private final StringRedisTemplate redis;
    private final DefaultRedisScript<List> tokenBucket = script("lua/token_bucket.lua");
    private final DefaultRedisScript<List> slidingWindow = script("lua/sliding_window.lua");
    private final java.util.function.Supplier<OptionalLong> testClock;

    public RedisRateLimiter(StringRedisTemplate redis) {
        this(redis, OptionalLong::empty);
    }

    /** For tests only: supplies the {@code now} argument so the scenario is deterministic. */
    public RedisRateLimiter(StringRedisTemplate redis, java.util.function.Supplier<OptionalLong> testClock) {
        this.redis = redis;
        this.testClock = testClock;
    }

    @Override
    public Decision tryAcquire(Rule rule, String key, long cost) {
        if (cost < 1 || cost > rule.maxCost()) throw new IllegalArgumentException("cost must be between 1 and " + rule.maxCost());
        String redisKey = "rl:{" + key + "}:" + rule.id();
        String now = testClock.get().isPresent() ? Long.toString(testClock.get().getAsLong()) : "";
        List<?> r = switch (rule.algorithm()) {
            case TOKEN_BUCKET -> redis.execute(tokenBucket, List.of(redisKey), Long.toString(rule.limit()),
                    Long.toString(rule.period().toMillis()), Long.toString(rule.burst()), Long.toString(cost), now);
            case SLIDING_WINDOW -> redis.execute(slidingWindow, List.of(redisKey), Long.toString(rule.limit()),
                    Long.toString(rule.period().toMillis()), Long.toString(cost), now);
        };
        return new Decision(((Long) r.get(0)) == 1L, rule.limit(), (Long) r.get(1), Duration.ofMillis((Long) r.get(2)), Duration.ofMillis((Long) r.get(3)));
    }

    private static DefaultRedisScript<List> script(String path) {
        DefaultRedisScript<List> s = new DefaultRedisScript<>();
        s.setLocation(new ClassPathResource(path));
        s.setResultType(List.class);
        return s;
    }
}
