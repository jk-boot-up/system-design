package com.jkbootup.urlshortener.redirect.resolve;

import java.time.Duration;
import java.util.Optional;

/** Shared cache (Redis). Implementations may throw on failure; the resolver treats that as a miss. */
public interface LinkCache {
    /** One round trip. A tombstone wins over a cached link. Empty means unknown. */
    Optional<Resolution> get(String key);

    void put(String key, Resolution resolution, Duration ttl);
}
