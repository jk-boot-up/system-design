package com.jkbootup.urlshortener.redirect.resolve;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.urlshortener.redirect.config.RedirectProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LinkResolverTest {
    static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final RedirectProperties props = new RedirectProperties(Duration.ofSeconds(5), 1000, Duration.ofHours(1), Duration.ofSeconds(60), Duration.ofHours(1));

    static class FakeCache implements LinkCache {
        final Map<String, Resolution> data = new HashMap<>();
        final Map<String, Duration> ttls = new HashMap<>();
        boolean failing;

        public synchronized Optional<Resolution> get(String key) {
            if (failing) throw new IllegalStateException("redis down");
            return Optional.ofNullable(data.get(key));
        }

        public synchronized void put(String key, Resolution r, Duration ttl) {
            if (failing) throw new IllegalStateException("redis down");
            data.put(key, r);
            ttls.put(key, ttl);
        }
    }

    static class FakeSource implements LinkSource {
        final Map<String, LinkRow> rows = new HashMap<>();
        final AtomicInteger calls = new AtomicInteger();
        volatile long delayMs;

        public Optional<LinkRow> find(String key) {
            calls.incrementAndGet();
            try { Thread.sleep(delayMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return Optional.ofNullable(rows.get(key));
        }
    }

    final FakeCache cache = new FakeCache();
    final FakeSource source = new FakeSource();

    LinkResolver resolver() {
        return new LinkResolver(cache, source, props, clock, new SimpleMeterRegistry());
    }

    @Test
    void missFillsTheCacheAndTheSecondLookupNeverTouchesTheDatabase() {
        source.rows.put("abc", new LinkRow("https://example.com/", 302, null, null));
        assertThat(resolver().resolve("abc")).isEqualTo(new Resolution.Found("https://example.com/", 302, null));
        assertThat(cache.data).containsKey("abc");
        assertThat(resolver().resolve("abc")).isInstanceOf(Resolution.Found.class);   // new resolver: empty in-process cache
        assertThat(source.calls).hasValue(1);
    }

    @Test
    void unknownKeysAreCachedNegativelyForTheShortTtl() {
        assertThat(resolver().resolve("nope")).isInstanceOf(Resolution.NotFound.class);
        assertThat(cache.ttls.get("nope")).isEqualTo(Duration.ofSeconds(60));
        resolver().resolve("nope");
        assertThat(source.calls).hasValue(1);
    }

    @Test
    void deletedAndExpiredRowsAreGoneNeverFound() {
        source.rows.put("del", new LinkRow("https://example.com/", 302, null, NOW.minusSeconds(5)));
        source.rows.put("exp", new LinkRow("https://example.com/", 302, NOW.minusSeconds(1), null));
        assertThat(resolver().resolve("del")).isInstanceOf(Resolution.Gone.class);
        assertThat(resolver().resolve("exp")).isInstanceOf(Resolution.Gone.class);
    }

    @Test
    void aCachedLinkThatExpiredSinceIsGone() {
        cache.data.put("soon", new Resolution.Found("https://example.com/", 302, NOW.minusSeconds(1)));
        assertThat(resolver().resolve("soon")).isInstanceOf(Resolution.Gone.class);
        assertThat(source.calls).hasValue(0);
    }

    @Test
    void aRedisOutageFallsBackToTheDatabaseInsteadOfFailing() {
        cache.failing = true;
        source.rows.put("abc", new LinkRow("https://example.com/", 301, null, null));
        assertThat(resolver().resolve("abc")).isEqualTo(new Resolution.Found("https://example.com/", 301, null));
    }

    @Test
    void positiveTtlIsJitteredAndNeverOutlivesTheLink() {
        LinkResolver r = resolver();
        for (int i = 0; i < 200; i++) {
            long ms = r.ttlFor(new Resolution.Found("https://e.com/", 302, null)).toMillis();
            assertThat(ms).isBetween(Duration.ofMinutes(54).toMillis(), Duration.ofMinutes(66).toMillis());
        }
        assertThat(r.ttlFor(new Resolution.Found("https://e.com/", 302, NOW.plusSeconds(30)))).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void concurrentMissesForOneKeyCauseOneDatabaseRead() throws Exception {
        source.delayMs = 200;
        source.rows.put("viral", new LinkRow("https://example.com/", 302, null, null));
        LinkResolver r = resolver();
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch go = new CountDownLatch(1);
        var futures = new java.util.ArrayList<Future<Resolution>>();
        for (int i = 0; i < 32; i++) futures.add(pool.submit(() -> { go.await(); return r.resolve("viral"); }));
        go.countDown();
        for (var f : futures) assertThat(f.get(10, TimeUnit.SECONDS)).isInstanceOf(Resolution.Found.class);
        pool.shutdown();
        assertThat(source.calls).hasValue(1);
    }
}
