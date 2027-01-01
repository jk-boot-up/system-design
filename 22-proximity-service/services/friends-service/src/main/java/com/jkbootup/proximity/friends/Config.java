package com.jkbootup.proximity.friends;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.time.Clock;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Map;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean Tokens tokens(FriendsProperties p, Clock clock) { return new Tokens(p.tokenSecret(), p.tokenTtl(), clock); }

    /** Shown under /actuator/health but not part of readiness: when Redis is away, sending all phones to other nodes would not help them. */
    @Bean HealthIndicator redis(Bus bus) { return () -> (bus.up() ? Health.up() : Health.down()).build(); }

    /** Each connection holds buffers of this size all the time. The messages are one short line, so the default of 8 KB would be memory for nothing. */
    @Bean ServletServerContainerFactoryBean webSocketContainer() {
        var c = new ServletServerContainerFactoryBean();
        c.setMaxTextMessageBufferSize(2 * 1024);
        c.setMaxBinaryMessageBufferSize(1024);
        return c;
    }

    /**
     * Compressing a line of 170 bytes saves little and costs every connection its own compressor, with about 300 KB of memory. Tomcat agrees to every offer and has no
     * switch for that, so it never gets to see the offer.
     */
    @Bean FilterRegistrationBean<Filter> noCompression() {
        var r = new FilterRegistrationBean<Filter>((request, response, chain) -> chain.doFilter(new WithoutExtensions((HttpServletRequest) request), response));
        r.addUrlPatterns("/ws/*");
        return r;
    }

    private static final class WithoutExtensions extends HttpServletRequestWrapper {
        private static final String OFFER = "Sec-WebSocket-Extensions";

        WithoutExtensions(HttpServletRequest request) { super(request); }

        @Override public String getHeader(String name) { return OFFER.equalsIgnoreCase(name) ? null : super.getHeader(name); }
        @Override public Enumeration<String> getHeaders(String name) { return OFFER.equalsIgnoreCase(name) ? Collections.emptyEnumeration() : super.getHeaders(name); }
        @Override public Enumeration<String> getHeaderNames() { return Collections.enumeration(Collections.list(super.getHeaderNames()).stream().filter(n -> !OFFER.equalsIgnoreCase(n)).toList()); }
    }

    /**
     * Answers 503 before a connection is made when the node has as many as it can hold. Otherwise the phones of a node that died would all move to the next one and
     * bring that down as well.
     */
    private record Door(FriendsSocket socket) implements HandshakeInterceptor {
        @Override public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Map<String, Object> attributes) {
            if (!socket.full()) return true;
            response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
            return false;
        }

        @Override public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Exception failure) { }
    }

    @Configuration
    @EnableWebSocket
    static class Sockets implements WebSocketConfigurer {
        private final FriendsSocket handler;
        private final FriendsProperties props;

        Sockets(FriendsSocket handler, FriendsProperties props) { this.handler = handler; this.props = props; }

        @Override
        public void registerWebSocketHandlers(WebSocketHandlerRegistry r) {
            r.addHandler(handler, "/ws/friends").addInterceptors(new Door(handler)).setAllowedOrigins(props.allowedOrigins().toArray(String[]::new));
        }
    }
}
