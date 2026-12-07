package com.jkbootup.ride;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param searchRadiusM   how far from the pickup a driver may be
 * @param offerTtl        how long a driver has to answer an offer before it moves to the next driver
 * @param locationMaxAge  a driver not heard from for this long is not offered trips
 * @param maxTripKm       longest accepted straight-line trip (guards against typos and abuse)
 */
@ConfigurationProperties("ride")
public record RideProperties(String tokenSecret, boolean devTokens, Duration tokenTtl, double searchRadiusM, int candidatesPerRound, Duration offerTtl,
                             Duration locationMaxAge, double maxTripKm, boolean sweeperEnabled) {
    public RideProperties {
        if (tokenSecret == null || tokenSecret.length() < 32) throw new IllegalArgumentException("ride.token-secret must be at least 32 characters");
    }
}
