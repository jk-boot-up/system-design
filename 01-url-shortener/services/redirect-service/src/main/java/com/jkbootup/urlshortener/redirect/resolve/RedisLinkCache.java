package com.jkbootup.urlshortener.redirect.resolve;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Key contract shared with url-service (design/04): {@code link:{key}} = "code|expiresEpochMs|target" ("0" when none),
 * {@code neg:{key}} = unknown key, {@code tomb:{key}} = deleted or expired.
 */
@Component
class RedisLinkCache implements LinkCache {
    private final StringRedisTemplate redis;

    RedisLinkCache(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Optional<Resolution> get(String key) {
        List<String> values = redis.opsForValue().multiGet(List.of("tomb:" + key, "link:" + key, "neg:" + key));
        if (values == null) return Optional.empty();
        if (values.get(0) != null) return Optional.of(new Resolution.Gone());
        if (values.get(1) != null) return parse(values.get(1));
        if (values.get(2) != null) return Optional.of(new Resolution.NotFound());
        return Optional.empty();
    }

    @Override
    public void put(String key, Resolution resolution, Duration ttl) {
        switch (resolution) {
            case Resolution.Found f -> redis.opsForValue().set("link:" + key,
                    f.redirectCode() + "|" + (f.expiresAt() == null ? 0 : f.expiresAt().toEpochMilli()) + "|" + f.target(), ttl);
            case Resolution.NotFound n -> redis.opsForValue().set("neg:" + key, "1", ttl);
            case Resolution.Gone g -> redis.opsForValue().set("tomb:" + key, "1", ttl);
        }
    }

    private static Optional<Resolution> parse(String value) {
        String[] parts = value.split("\\|", 3);      // a malformed entry is treated as a miss and overwritten
        if (parts.length != 3) return Optional.empty();
        try {
            long expires = Long.parseLong(parts[1]);
            return Optional.of(new Resolution.Found(parts[2], Integer.parseInt(parts[0]), expires == 0 ? null : Instant.ofEpochMilli(expires)));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
