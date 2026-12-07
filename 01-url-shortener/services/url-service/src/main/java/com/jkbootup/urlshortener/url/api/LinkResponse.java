package com.jkbootup.urlshortener.url.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record LinkResponse(String key, String shortUrl, String target, int redirectCode, Instant createdAt, Instant expiresAt,
                           String deleteToken) {}
