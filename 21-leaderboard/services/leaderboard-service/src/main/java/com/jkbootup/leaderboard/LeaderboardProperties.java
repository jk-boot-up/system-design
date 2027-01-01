package com.jkbootup.leaderboard;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param store         "redis", or "memory" for the hand-written skip list inside the process (one node only)
 * @param redisNodes    host:port of every Redis; shard i lives on node i modulo their number
 * @param shards        logical shards; more than nodes, so a node can be added by moving whole shards
 * @param exactUpTo     mode "auto" counts exactly when the estimate is at most this rank
 * @param epsilon       growth factor of the kept places; the estimate is wrong by at most half of it
 * @param topCache      how long one node may answer the head of a board from its own memory
 * @param closingGrace  wait after the end of a board; longer than the longest transaction, so no score is still on its way
 * @param keepPlaces    how many final places are archived when a board closes
 * @param maxInFlight   requests a node works on at once; the next one gets 503 immediately
 * @param jobs          whether this node runs the background jobs (tests call them by hand)
 */
@ConfigurationProperties("leaderboard")
public record LeaderboardProperties(String store, List<String> redisNodes, int shards, Duration redisTimeout, String tokenSecret, boolean devTokens,
                                    List<String> admins, Duration tokenTtl, Duration runTtl, long startBonus, long pointsPerSecond, long exactUpTo,
                                    double epsilon, Duration summaryInterval, Duration topCache, Duration closingGrace, int keepPlaces, int maxInFlight, boolean jobs) {}
