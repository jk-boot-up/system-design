package com.jkbootup.proximity.friends;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("friends")
public record FriendsProperties(String redisUri, String tokenSecret, boolean devTokens, List<String> allowedOrigins, Duration tokenTtl, double nearbyMetres,
                                Duration minInterval, double minMoveMetres, Duration heartbeat, Duration positionTtl, double approximateCellMetres,
                                Duration helloTimeout, Duration reconcileInterval, int maxConnections) {
    public FriendsProperties {
        if (tokenSecret == null || tokenSecret.length() < 32) throw new IllegalArgumentException("FRIENDS_TOKEN_SECRET must have at least 32 characters");
        if (positionTtl.compareTo(heartbeat.multipliedBy(2)) < 0) throw new IllegalArgumentException("position-ttl must survive one lost heartbeat");
    }
}
