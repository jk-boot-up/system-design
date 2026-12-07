package com.jkbootup.chat;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param tokenSecret     HMAC key for access tokens (32+ characters); in production the tokens come from the identity provider instead
 * @param devTokens       enables POST /api/v1/dev/token, which issues a token for any user name: never in production
 * @param presenceTtl     a connection counts as online this long after its last heartbeat
 * @param maxGroupMembers fan-out on write costs one publish per member; larger groups need a different design (see ADR 0004)
 */
@ConfigurationProperties("chat")
public record ChatProperties(String tokenSecret, boolean devTokens, Duration tokenTtl, Duration presenceTtl, int maxGroupMembers, int maxMessageChars,
                             int sendBufferBytes, Duration sendTimeout) {
    public ChatProperties {
        if (tokenSecret == null || tokenSecret.length() < 32) throw new IllegalArgumentException("chat.token-secret must be at least 32 characters");
    }
}
