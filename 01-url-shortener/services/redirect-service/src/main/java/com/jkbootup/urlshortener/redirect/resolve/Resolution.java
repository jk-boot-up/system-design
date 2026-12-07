package com.jkbootup.urlshortener.redirect.resolve;

import java.time.Instant;

/** What a short key means right now. */
public sealed interface Resolution {
    record Found(String target, int redirectCode, Instant expiresAt) implements Resolution {
        public boolean expired(Instant now) {
            return expiresAt != null && !expiresAt.isAfter(now);
        }
    }

    record NotFound() implements Resolution {}

    /** Deleted or expired: answers 410, never another link's target. */
    record Gone() implements Resolution {}
}
