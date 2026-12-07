package com.jkbootup.urlshortener.url.link;

import java.time.Instant;

public record StoredLink(String key, String target, int redirectCode, String deleteTokenHash, String idempotencyKey,
                         Instant createdAt, Instant expiresAt, Instant deletedAt) {
    public boolean isGone(Instant now) {
        return deletedAt != null || (expiresAt != null && !expiresAt.isAfter(now));
    }
}
