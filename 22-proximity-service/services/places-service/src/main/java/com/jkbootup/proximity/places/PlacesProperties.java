package com.jkbootup.proximity.places;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("places")
public record PlacesProperties(String tokenSecret, boolean devTokens, boolean compare, String index, String readUrl, int seedCount, Duration pollInterval,
                               Duration tokenTtl, Duration detailsTtl, double maxRadiusMetres) {
    public PlacesProperties {
        // Refuse to start with a guessable secret: a service that starts with a default secret is open, and nobody notices.
        if (tokenSecret == null || tokenSecret.length() < 32) throw new IllegalArgumentException("PLACES_TOKEN_SECRET must have at least 32 characters");
    }
}
