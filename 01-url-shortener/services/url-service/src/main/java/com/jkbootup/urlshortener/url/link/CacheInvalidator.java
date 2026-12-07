package com.jkbootup.urlshortener.url.link;

/** Keeps the redirect cache honest after a write. Best-effort: the database is the truth, cache TTLs are the backstop. */
public interface CacheInvalidator {
    /** A new link may be sitting behind a "not found" entry (custom alias looked up before it existed). */
    void linkCreated(String key);

    /** Writes a tombstone so no cached copy can resurrect the link, and drops the cached link. */
    void linkDeleted(String key);
}
