package com.jkbootup.auction;

import com.jkbootup.auction.api.Tokens;
import com.jkbootup.auction.core.BidRules;
import com.jkbootup.auction.live.LiveBus;
import com.jkbootup.auction.live.LiveHub;
import com.jkbootup.auction.live.RedisLiveBus;
import com.jkbootup.auction.service.HandoverClient;
import com.jkbootup.auction.service.HttpHandoverClient;
import com.jkbootup.auction.store.DatabaseClock;
import com.jkbootup.auction.store.TimeSource;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class Config {
    /** Only for tokens and for the clock that viewers see. Bids and endings use the {@link TimeSource}. */
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean TimeSource timeSource(JdbcClient jdbc) { return new DatabaseClock(jdbc); }

    @Bean Tokens tokens(AuctionProperties p, Clock clock) { return new Tokens(p.tokenSecret(), p.tokenTtl(), clock); }

    @Bean BidRules bidRules(AuctionProperties p) { return new BidRules(p.extensionWindow()); }

    @Bean TransactionTemplate transactions(PlatformTransactionManager m) { return new TransactionTemplate(m); }

    @Bean LiveBus liveBus(AuctionProperties p, JsonMapper json) { return new RedisLiveBus(p.redisUri(), json); }

    @Bean LiveHub liveHub(AuctionProperties p, LiveBus bus) { return new LiveHub(bus, p.frameGap(), p.heartbeat(), p.maxViewers()); }

    @Bean HandoverClient handoverClient(AuctionProperties p, Clock clock) { return new HttpHandoverClient(p.settlementUrl(), p.handoverSecret(), clock); }
}
