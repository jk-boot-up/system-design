package com.jkbootup.feed;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param celebrityThreshold  an author with at least this many followers is NOT fanned out on write; their posts are pulled at read time
 * @param timelineSize        entries kept per user in the cached timeline
 * @param nodeId              0..1023, unique per running instance (it is part of every post id)
 * @param maxFollowing        a user may follow at most this many accounts (bounds the read-time merge)
 */
@ConfigurationProperties("feed")
public record FeedProperties(String tokenSecret, boolean devTokens, Duration tokenTtl, int nodeId, int celebrityThreshold, int timelineSize,
                             Duration timelineTtl, int maxPostChars, int maxFollowing, int fanoutPageSize, int fanoutWorkers) {
    public FeedProperties {
        if (tokenSecret == null || tokenSecret.length() < 32) throw new IllegalArgumentException("feed.token-secret must be at least 32 characters");
        if (nodeId < 0 || nodeId > 1023) throw new IllegalArgumentException("feed.node-id must be 0..1023");
    }
}
