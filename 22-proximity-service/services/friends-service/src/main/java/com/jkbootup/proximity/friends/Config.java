package com.jkbootup.proximity.friends;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean Tokens tokens(FriendsProperties p, Clock clock) { return new Tokens(p.tokenSecret(), p.tokenTtl(), clock); }

    /** Shown under /actuator/health but not part of readiness: when Redis is away, sending all phones to other nodes would not help them. */
    @Bean HealthIndicator redis(Bus bus) { return () -> (bus.up() ? Health.up() : Health.down()).build(); }

    @Configuration
    @EnableWebSocket
    static class Sockets implements WebSocketConfigurer {
        private final FriendsSocket handler;
        private final FriendsProperties props;

        Sockets(FriendsSocket handler, FriendsProperties props) { this.handler = handler; this.props = props; }

        @Override
        public void registerWebSocketHandlers(WebSocketHandlerRegistry r) {
            r.addHandler(handler, "/ws/friends").setAllowedOrigins(props.allowedOrigins().toArray(String[]::new));
        }
    }
}
