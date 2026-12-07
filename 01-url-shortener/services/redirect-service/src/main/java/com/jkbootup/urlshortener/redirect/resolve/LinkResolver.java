package com.jkbootup.urlshortener.redirect.resolve;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.jkbootup.urlshortener.redirect.config.RedirectProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * key → Resolution through three levels: in-process (short TTL, absorbs viral keys, one load per key at a time),
 * Redis (cache-aside, with negative and tombstone entries), then the database. A cache failure is never a request failure.
 */
@Service
public class LinkResolver {
    private static final Logger log = LoggerFactory.getLogger(LinkResolver.class);

    private final LinkCache l2;
    private final LinkSource source;
    private final RedirectProperties props;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final Cache<String, Resolution> l1;

    LinkResolver(LinkCache l2, LinkSource source, RedirectProperties props, Clock clock, MeterRegistry metrics) {
        this.l2 = l2;
        this.source = source;
        this.props = props;
        this.clock = clock;
        this.metrics = metrics;
        this.l1 = Caffeine.newBuilder().maximumSize(props.l1MaxSize()).expireAfterWrite(props.l1Ttl()).build();
    }

    public Resolution resolve(String key) {
        Resolution r = l1.get(key, this::load);
        if (r instanceof Resolution.Found f && f.expired(clock.instant())) return new Resolution.Gone();
        return r;
    }

    private Resolution load(String key) {
        try {
            var cached = l2.get(key);
            if (cached.isPresent()) {
                count("redis");
                return cached.get();
            }
        } catch (RuntimeException e) {
            count("redis_error");
            log.warn("cache read failed, using the database: {}", e.toString());
        }
        Resolution r = fromSource(key);
        try {
            l2.put(key, r, ttlFor(r));
        } catch (RuntimeException e) {
            count("redis_error");
            log.warn("cache write failed: {}", e.toString());
        }
        return r;
    }

    private Resolution fromSource(String key) {
        Instant now = clock.instant();
        var row = source.find(key);
        if (row.isEmpty()) {
            count("db_miss");
            return new Resolution.NotFound();
        }
        LinkRow l = row.get();
        count("db");
        if (l.deletedAt() != null || (l.expiresAt() != null && !l.expiresAt().isAfter(now))) return new Resolution.Gone();
        return new Resolution.Found(l.target(), l.redirectCode(), l.expiresAt());
    }

    /** Positive entries get ±10 % jitter (no synchronised expiry) and never outlive the link itself. */
    Duration ttlFor(Resolution r) {
        return switch (r) {
            case Resolution.NotFound n -> props.negativeTtl();
            case Resolution.Gone g -> props.goneTtl();
            case Resolution.Found f -> {
                long ms = props.linkTtl().toMillis();
                ms = (long) (ms * (0.9 + 0.2 * ThreadLocalRandom.current().nextDouble()));
                if (f.expiresAt() != null) ms = Math.min(ms, Math.max(1, Duration.between(clock.instant(), f.expiresAt()).toMillis()));
                yield Duration.ofMillis(ms);
            }
        };
    }

    private void count(String source) {
        metrics.counter("redirect.resolve", "source", source).increment();
    }
}
