package com.jkbootup.urlshortener.redirect.resolve;

import java.time.Instant;

public record LinkRow(String target, int redirectCode, Instant expiresAt, Instant deletedAt) {}
