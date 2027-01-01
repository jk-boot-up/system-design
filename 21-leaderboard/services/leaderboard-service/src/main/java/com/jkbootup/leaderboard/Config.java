package com.jkbootup.leaderboard;

import com.jkbootup.leaderboard.core.ScoreRule;
import com.jkbootup.leaderboard.core.ShardRouter;
import com.jkbootup.leaderboard.core.SignedTokens;
import com.jkbootup.leaderboard.store.RedisShardStore;
import com.jkbootup.leaderboard.store.ShardStore;
import com.jkbootup.leaderboard.store.SkipListShardStore;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean SignedTokens signedTokens(LeaderboardProperties p, Clock clock) { return new SignedTokens(p.tokenSecret(), clock); }

    @Bean ScoreRule scoreRule(LeaderboardProperties p) { return new ScoreRule(p.startBonus(), p.pointsPerSecond()); }

    @Bean ShardRouter shardRouter(LeaderboardProperties p) { return new ShardRouter(p.shards()); }

    @Bean(destroyMethod = "close")
    ShardStore shardStore(LeaderboardProperties p, ShardRouter router) {
        return switch (p.store()) {
            case "redis" -> new RedisShardStore(p.redisNodes(), router, p.redisTimeout());
            case "memory" -> new SkipListShardStore(router, 42);
            default -> throw new IllegalArgumentException("leaderboard.store must be redis or memory, not " + p.store());
        };
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "leaderboard.jobs", havingValue = "true")
    static class Jobs {}
}
