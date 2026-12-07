package com.jkbootup.urlshortener.redirect.resolve;

import java.util.Optional;

/** The system of record (a read-only view of the {@code links} table owned by url-service). */
public interface LinkSource {
    Optional<LinkRow> find(String key);
}
