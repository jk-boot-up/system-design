package com.jkbootup.crawler;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param userAgent             sent on every request; robots.txt groups are matched on {@code agentToken}
 * @param allowPrivateAddresses false in production: the crawler refuses loopback, private and link-local targets (SSRF); true only in tests
 */
@ConfigurationProperties("crawler")
public record CrawlerProperties(String userAgent, String agentToken, Duration politenessDelay, int workers, int maxPagesLimit, int maxDepthLimit,
                                int maxBodyBytes, Duration connectTimeout, Duration requestTimeout, Duration robotsTtl, int maxRedirects,
                                int maxQueuedPerHost, boolean allowPrivateAddresses, int maxConcurrentCrawls) {}
