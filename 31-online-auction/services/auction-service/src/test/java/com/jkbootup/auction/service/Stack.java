package com.jkbootup.auction.service;

import com.jkbootup.auction.AuctionProperties;
import com.jkbootup.auction.core.Auction;
import com.jkbootup.auction.core.BidRules;
import com.jkbootup.auction.live.LiveHub;
import com.jkbootup.auction.store.AuctionStore;
import com.jkbootup.auction.store.DatabaseClock;
import com.jkbootup.auction.store.NoticeStore;
import com.jkbootup.auction.store.OutboxStore;
import com.jkbootup.auction.store.TimeSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** What all container tests share: one PostgreSQL, one Redis, one application whose clockwork is off so that tests decide when jobs run. */
@Tag("containers")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "auction.token-secret=0123456789abcdef0123456789abcdef", "auction.handover-secret=fedcba9876543210fedcba9876543210",
    "auction.dev-tokens=true", "auction.jobs-enabled=false", "auction.minimum-duration=1s", "auction.heartbeat=200ms", "auction.frame-gap=5ms"})
@Timeout(90)
abstract class Stack {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.4.8-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("auction.redis-uri", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
    }

    /** The real database clock, moved forward on demand. */
    static final class MovableTime implements TimeSource {
        private final TimeSource real;
        volatile Duration ahead = Duration.ZERO;

        MovableTime(TimeSource real) { this.real = real; }

        @Override public Instant now() { return real.now().plus(ahead); }
    }

    /** The settlement service as the auction service sees it. */
    static final class FakeSettlement implements HandoverClient {
        final List<String> received = new CopyOnWriteArrayList<>();
        volatile boolean down, answerLost;

        @Override public void deliver(String order) throws IOException {
            if (down) throw new IOException("connection refused");
            received.add(order);
            if (answerLost) throw new IOException("connection reset after the other side had saved the order");
        }
    }

    @TestConfiguration
    static class Doubles {
        @Bean @Primary MovableTime movableTime(JdbcClient jdbc) { return new MovableTime(new DatabaseClock(jdbc)); }

        @Bean @Primary FakeSettlement fakeSettlement() { return new FakeSettlement(); }
    }

    @Autowired AuctionStore store;
    @Autowired OutboxStore outbox;
    @Autowired NoticeStore notices;
    @Autowired AuctionService auctions;
    @Autowired BiddingService bidding;
    @Autowired Endings endings;
    @Autowired OutboxRelay relay;
    @Autowired BidRules rules;
    @Autowired MovableTime time;
    @Autowired FakeSettlement settlement;
    @Autowired TransactionTemplate tx;
    @Autowired LiveHub hub;
    @Autowired JsonMapper json;
    @Autowired AuctionProperties properties;
    @Autowired JdbcClient jdbc;
    @LocalServerPort int port;

    @BeforeEach void clean() {
        jdbc.sql("TRUNCATE auction, bid, outbox, notice").update();
        time.ahead = Duration.ZERO;
        settlement.received.clear();
        settlement.down = settlement.answerLost = false;
    }

    /** Another node of the service: its own mailboxes and its own memory, the same database. */
    BiddingService anotherNode() { return new BiddingService(store, endings, rules, time, tx, hub, new SimpleMeterRegistry(), properties); }

    Auction camera(Duration length) { return auctions.create("seller", "Camera", 50_00, null, null, length, key()); }

    static String key() { return UUID.randomUUID().toString(); }

    int count(String sql, Object... args) { return jdbc.sql(sql).params(args).query(Integer.class).single(); }
}
