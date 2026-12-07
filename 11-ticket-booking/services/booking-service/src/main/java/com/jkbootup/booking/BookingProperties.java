package com.jkbootup.booking;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param maxSeatsPerHold how many seats one buyer may hold at once
 * @param holdTtl         default time a buyer has to pay after choosing seats
 * @param payWindow       a hold being paid is protected for at least this long, so a slow payment cannot lose its seats
 * @param passTtl         how long an admitted waiting-room pass stays valid
 */
@ConfigurationProperties("booking")
public record BookingProperties(String tokenSecret, boolean devTokens, Duration tokenTtl, List<String> adminUsers, int maxSeatsPerHold, Duration holdTtl, Duration payWindow,
                                Duration passTtl, int maxSeatsPerEvent, boolean sweeperEnabled, Duration seatMapCache) {
    public BookingProperties {
        if (tokenSecret == null || tokenSecret.length() < 32) throw new IllegalArgumentException("booking.token-secret must be at least 32 characters");
    }
}
