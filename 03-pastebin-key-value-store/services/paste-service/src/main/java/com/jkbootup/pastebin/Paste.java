package com.jkbootup.pastebin;

import java.time.Instant;

/** What is stored in the key-value store under {@code paste:{id}}, as JSON. The delete token is kept only as its SHA-256. */
public record Paste(String content, String language, Instant createdAt, Instant expiresAt, String deleteTokenHash, int sizeBytes) {}
