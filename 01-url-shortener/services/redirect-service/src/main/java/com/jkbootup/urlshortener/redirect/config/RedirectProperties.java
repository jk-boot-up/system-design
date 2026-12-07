package com.jkbootup.urlshortener.redirect.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code linkTtl} is a backstop: deletes normally reach the cache at once through the tombstone written by url-service. */
@ConfigurationProperties("redirect")
public record RedirectProperties(Duration l1Ttl, long l1MaxSize, Duration linkTtl, Duration negativeTtl, Duration goneTtl) {}
