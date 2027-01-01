package com.jkbootup.auction;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param extensionWindow a bid with less time left than this moves the end to "now plus this window"
 * @param maxBatch        bids of one auction that share one transaction; 1 gives the plain "lock the row for every bid" design
 * @param mailboxCapacity bids of one auction that may wait in this node before new ones are told to come back
 * @param frameGap        shortest time between two updates to one viewer; what happens in between is merged
 * @param refreshInterval how often watched auctions are re-read from the database, in case a live message was lost
 */
@ConfigurationProperties("auction")
public record AuctionProperties(
        String tokenSecret, @DefaultValue("false") boolean devTokens, @DefaultValue("12h") Duration tokenTtl,
        String handoverSecret, URI settlementUrl, String redisUri,
        @DefaultValue("30s") Duration extensionWindow, @DefaultValue("5s") Duration minimumDuration, @DefaultValue("30d") Duration maximumDuration,
        @DefaultValue("64") int maxBatch, @DefaultValue("2000") int mailboxCapacity, @DefaultValue("5s") Duration bidTimeout,
        @DefaultValue("100ms") Duration frameGap, @DefaultValue("15s") Duration heartbeat, @DefaultValue("2s") Duration refreshInterval,
        @DefaultValue("5000") int maxViewers) { }
