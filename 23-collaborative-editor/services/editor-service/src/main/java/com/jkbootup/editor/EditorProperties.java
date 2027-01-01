package com.jkbootup.editor;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param node           name of this server, unique among all; empty means "make one up"
 * @param publicUrls     addresses under which browsers reach the servers when there is no load balancer; empty means "where the page came from"
 * @param maxConnections how many editors this server takes; each one holds about 120 KB of the heap, so the number belongs to the size of the heap
 * @param allowedOrigins pages that may open a connection, besides our own
 */
@ConfigurationProperties("editor")
public record EditorProperties(String node, String tokenSecret, boolean devTokens, Duration tokenTtl, List<String> publicUrls, List<String> allowedOrigins,
                               int snapshotEvery, Duration observeEvery, double messagesPerSecond, double messageBurst,
                               int outboundMessages, long outboundChars, boolean compressMessages, int maxConnections, String redisHost, int redisPort) {
}
