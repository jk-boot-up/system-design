package com.jkbootup.cache.catalog;

import com.jkbootup.cache.client.CacheClient;
import com.jkbootup.cache.client.LoadingCache;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class CacheConfig {
    @Bean(destroyMethod = "close")
    CacheClient cacheClient(CatalogProperties p) {
        return new CacheClient(CacheClient.Settings.of(p.cacheSeeds(), p.cachePassword()));
    }

    @Bean
    LoadingCache loadingCache(CacheClient client, CatalogProperties p, MeterRegistry registry) {
        LoadingCache cache = new LoadingCache(client, new LoadingCache.Settings(p.ttl(), p.absentTtl(), 0.1, 1.0, Duration.ofSeconds(3),
                p.maxConcurrentLoads(), Duration.ofMillis(500), 1000, p.nearTtl()));
        var c = cache.counters;
        Map<String, LongAdder> answers = Map.of("near", c.near, "hit", c.hits, "load", c.loads, "waited", c.waited, "shared", c.shared,
                "direct", c.direct);
        answers.forEach((source, n) -> FunctionCounter.builder("catalog.cache.answers", n, LongAdder::sum).tag("source", source).register(registry));
        FunctionCounter.builder("catalog.cache.early.refreshes", c.earlyRefreshes, LongAdder::sum).register(registry);
        FunctionCounter.builder("catalog.cache.refused.stores", c.refusedStores, LongAdder::sum).register(registry);
        FunctionCounter.builder("catalog.cache.rejected.loads", c.rejectedLoads, LongAdder::sum).register(registry);
        FunctionCounter.builder("catalog.cache.failures", client.failures, LongAdder::sum).register(registry);
        Gauge.builder("catalog.cache.map.nodes", client, x -> x.map().nodes().size()).register(registry);
        return cache;
    }
}
