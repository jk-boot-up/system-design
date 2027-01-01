package com.jkbootup.editor;

import com.jkbootup.editor.api.EditorSocket;
import com.jkbootup.editor.api.Tokens;
import com.jkbootup.editor.bus.DocumentBus;
import com.jkbootup.editor.bus.RedisDocumentBus;
import com.jkbootup.editor.session.SessionRegistry;
import com.jkbootup.editor.session.SessionSettings;
import com.jkbootup.editor.store.DocumentStore;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
class Config {

    @Bean
    SessionSettings sessionSettings(EditorProperties p) {
        String node = p.node() == null || p.node().isBlank() ? "node-" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextInt()) : p.node();
        SessionSettings s = SessionSettings.standard(node);
        return new SessionSettings(node, p.snapshotEvery(), s.maxBatch(), s.catchUpByLog(), s.presenceEveryMs(), s.presenceLeaseMs(), s.idleMs(), s.limits());
    }

    @Bean
    RedisDocumentBus documentBus(EditorProperties p, MeterRegistry metrics) {
        return new RedisDocumentBus(p.redisHost(), p.redisPort(), metrics);
    }

    @Bean
    SessionRegistry sessionRegistry(DocumentStore store, DocumentBus bus, SessionSettings settings, MeterRegistry metrics) {
        return new SessionRegistry(store, bus, settings, metrics, System::currentTimeMillis);
    }

    @Bean
    Tokens tokens(EditorProperties p) {
        return new Tokens(p.tokenSecret(), p.tokenTtl().toMillis(), System::currentTimeMillis);
    }

    @Bean
    ServletServerContainerFactoryBean webSocketContainer() {
        ServletServerContainerFactoryBean c = new ServletServerContainerFactoryBean();
        // Every connection holds a buffer of this many characters all the time. Nearly all messages are far shorter; a longer one arrives in parts.
        c.setMaxTextMessageBufferSize(8 * 1024);
        c.setMaxSessionIdleTimeout(60_000L);            // the editor sends a ping every 15 seconds
        return c;
    }

    @Bean
    WebSocketConfigurer webSocketConfigurer(EditorSocket socket, EditorProperties p) {
        return new WebSocketConfigurer() {
            @Override
            public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
                registry.addHandler(socket, "/ws").addInterceptors(new Door(socket)).setAllowedOrigins(p.allowedOrigins().toArray(String[]::new));
            }
        };
    }

    /** Answers 503 before a connection is made. The client takes the next address, and a load balancer understands it too. */
    private record Door(EditorSocket socket) implements HandshakeInterceptor {
        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Map<String, Object> attributes) {
            if (!socket.full()) return true;
            response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
            return false;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Exception failure) { }
    }

    /**
     * Browsers offer to compress messages. Whether the server agrees is a setting, because it is a trade: processor time and memory for bytes. Tomcat always
     * adds its own extensions to the ones it is given, so an empty list does not switch compression off. What does is that Tomcat never sees the offer.
     */
    @Bean
    FilterRegistrationBean<Filter> compressionOffer(EditorProperties p) {
        var r = new FilterRegistrationBean<Filter>((request, response, chain) -> chain.doFilter(p.compressMessages() ? request : new WithoutExtensions((HttpServletRequest) request), response));
        r.addUrlPatterns("/ws");
        return r;
    }

    private static final class WithoutExtensions extends HttpServletRequestWrapper {
        private static final String OFFER = "Sec-WebSocket-Extensions";

        WithoutExtensions(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getHeader(String name) {
            return OFFER.equalsIgnoreCase(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return OFFER.equalsIgnoreCase(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            return Collections.enumeration(Collections.list(super.getHeaderNames()).stream().filter(n -> !OFFER.equalsIgnoreCase(n)).toList());
        }
    }

    @Configuration
    static class Clockwork {
        private final SessionRegistry sessions;
        private final RedisDocumentBus bus;

        Clockwork(SessionRegistry sessions, RedisDocumentBus bus) {
            this.sessions = sessions;
            this.bus = bus;
        }

        @Scheduled(fixedDelayString = "${editor.observe-every}")
        void observe() {
            sessions.observe();
        }

        @Scheduled(fixedDelay = 15_000)
        void refreshSubscriptions() {
            bus.refresh();
        }
    }
}
