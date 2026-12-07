package com.jkbootup.notify;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param maxAttempts        sends per delivery before it is parked as DEAD
 * @param backoffBase        first retry delay ceiling; doubles each attempt up to {@code backoffCap} (full jitter)
 * @param lease              how long a worker owns a delivery it claimed; after this another worker may take it (crash recovery)
 * @param ratePerUserPerHour NORMAL-priority deliveries per user and channel per hour; CRITICAL is exempt
 */
@ConfigurationProperties("notify")
public record NotifyProperties(boolean dispatcherEnabled, Duration pollInterval, int batchSize, int maxAttempts, Duration backoffBase,
                               Duration backoffCap, Duration lease, int ratePerUserPerHour) {}
