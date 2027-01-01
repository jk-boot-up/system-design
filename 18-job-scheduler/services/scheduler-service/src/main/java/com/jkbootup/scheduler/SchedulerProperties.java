package com.jkbootup.scheduler;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param clientTokens "tenant:token,tenant:token"; the scheduler does not start without them. */
@ConfigurationProperties("scheduler")
public record SchedulerProperties(
        @DefaultValue("node") String nodeName,
        @DefaultValue("true") boolean nodeEnabled,
        @DefaultValue("10s") Duration shardLease,
        @DefaultValue("3s") Duration shardRenew,
        @DefaultValue("60s") Duration horizon,
        @DefaultValue("10s") Duration loadInterval,
        @DefaultValue("10ms") Duration tick,
        @DefaultValue("500") int fireBatch,
        @DefaultValue("2") int fireThreads,
        @DefaultValue("15s") Duration taskLease,
        @DefaultValue("200ms") Duration readyProbe,
        @DefaultValue("1s") Duration reapInterval,
        @DefaultValue("7d") Duration keepHistory,
        @DefaultValue("10000") int maxJobsPerTenant,
        @DefaultValue("0ms") Duration wallClockError,
        String clientTokens,
        String workerToken) {

    public SchedulerProperties {
        // The owner stops firing two seconds before its lease ends, so there must be time for at least two tries to renew.
        if (shardRenew.multipliedBy(2).plusSeconds(2).compareTo(shardLease) > 0)
            throw new IllegalArgumentException("scheduler.shard-lease must be at least twice shard-renew plus two seconds");
        if (loadInterval.multipliedBy(2).compareTo(horizon) > 0)
            throw new IllegalArgumentException("scheduler.horizon must be at least twice load-interval");
    }
}
