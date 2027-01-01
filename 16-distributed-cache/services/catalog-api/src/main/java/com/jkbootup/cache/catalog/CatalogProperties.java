package com.jkbootup.cache.catalog;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param slowQueryMillis extra time in every load, to stand for a query that joins many tables; 0 outside of demos
 * @param demoMode        lets a request choose its protection against stampedes, to show what happens without
 */
@Validated
@ConfigurationProperties("catalog")
public record CatalogProperties(@NotEmpty List<String> cacheSeeds, @Size(min = 16) String cachePassword, @Size(min = 16) String adminKey,
                                Duration ttl, Duration absentTtl, Duration nearTtl, @Min(1) int maxConcurrentLoads, Duration secondDeleteAfter,
                                @Min(0) int slowQueryMillis, boolean demoMode, @Min(0) int seedProducts) {
}
