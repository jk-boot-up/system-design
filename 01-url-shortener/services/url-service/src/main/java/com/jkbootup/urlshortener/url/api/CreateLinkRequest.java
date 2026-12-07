package com.jkbootup.urlshortener.url.api;

import java.time.Instant;

public record CreateLinkRequest(String target, String alias, Instant expiresAt, Integer redirectCode) {}
