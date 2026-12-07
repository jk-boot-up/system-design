package com.jkbootup.urlshortener.url.config;

import com.jkbootup.urlshortener.url.link.CacheInvalidator;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Key contract shared with redirect-service (design/04): {@code link:}, {@code neg:}, {@code tomb:} + key. */
@Component
class RedisCacheInvalidator implements CacheInvalidator {
    private static final Logger log = LoggerFactory.getLogger(RedisCacheInvalidator.class);
    private static final Duration TOMBSTONE_TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redis;

    RedisCacheInvalidator(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void linkCreated(String key) {
        try {
            redis.delete("neg:" + key);
        } catch (RuntimeException e) {
            log.warn("could not clear the negative cache entry for {}: {}", key, e.toString());
        }
    }

    @Override
    public void linkDeleted(String key) {
        try {
            redis.opsForValue().set("tomb:" + key, "1", TOMBSTONE_TTL);
            redis.delete(List.of("link:" + key, "neg:" + key));
        } catch (RuntimeException e) {
            log.warn("could not invalidate the cache for deleted link {}; entries expire by TTL: {}", key, e.toString());
        }
    }
}
