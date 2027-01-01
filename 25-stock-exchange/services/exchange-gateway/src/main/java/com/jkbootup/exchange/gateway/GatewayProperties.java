package com.jkbootup.exchange.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/** @param devTokens lets anybody ask for a token of any account; only for a local stack */
@ConfigurationProperties("exchange")
public record GatewayProperties(List<String> engines, String engineSecret, String tokenSecret, boolean devTokens, Duration answerTimeout) {
    public GatewayProperties {
        if (engineSecret == null || engineSecret.length() < 32 || tokenSecret == null || tokenSecret.length() < 32) {
            throw new IllegalArgumentException("EXCHANGE_SECRET and EXCHANGE_TOKEN_SECRET must have at least 32 characters");
        }
        if (engineSecret.equals(tokenSecret)) throw new IllegalArgumentException("the two secrets must differ: one is for machines, one for members");
    }
}
