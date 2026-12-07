package com.jkbootup.feed;

import com.jkbootup.feed.core.SnowflakeId;
import com.jkbootup.feed.core.TokenService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean TokenService tokenService(FeedProperties p, Clock clock) { return new TokenService(p.tokenSecret(), p.tokenTtl(), clock); }

    @Bean SnowflakeId snowflake(FeedProperties p, Clock clock) { return new SnowflakeId(p.nodeId(), clock); }
}
