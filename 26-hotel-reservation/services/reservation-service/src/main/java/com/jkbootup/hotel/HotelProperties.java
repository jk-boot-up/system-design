package com.jkbootup.hotel;

import com.jkbootup.hotel.inventory.Strategy;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param holdTtl     how long a guest has to pay
 * @param payWindow   how long a payment may stay unanswered before the reconciler asks the provider; must be longer than paymentsTimeout
 * @param retryWindow what a guest gets at least after a declined or lost payment, to try another card
 * @param cacheTtl    the longest time a search result can be out of date
 */
@ConfigurationProperties("hotel")
public record HotelProperties(String tokenSecret, Duration tokenTtl, boolean devMode, Strategy strategy, Duration holdTtl, Duration payWindow, Duration retryWindow, int maxLiveHolds,
                              int maxNights, int maxRooms, int horizonDays, Duration cacheTtl, String paymentsUrl, Duration paymentsTimeout, boolean jobsEnabled) {
    public HotelProperties {
        if (strategy == Strategy.UNPROTECTED) throw new IllegalArgumentException("hotel.strategy=UNPROTECTED sells the same room twice; it exists for the laboratory only");
        if (payWindow.compareTo(paymentsTimeout) <= 0) throw new IllegalArgumentException("hotel.pay-window must be longer than hotel.payments-timeout");
    }
}
