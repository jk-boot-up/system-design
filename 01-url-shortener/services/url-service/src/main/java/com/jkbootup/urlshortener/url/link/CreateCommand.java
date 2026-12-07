package com.jkbootup.urlshortener.url.link;

import java.time.Instant;

public record CreateCommand(String target, String alias, Instant expiresAt, Integer redirectCode, String idempotencyKey) {}
