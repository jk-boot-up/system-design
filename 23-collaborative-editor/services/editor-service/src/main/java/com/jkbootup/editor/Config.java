package com.jkbootup.editor;

import com.jkbootup.editor.api.EditorSocket;
import com.jkbootup.editor.api.Tokens;
import com.jkbootup.editor.bus.DocumentBus;
import com.jkbootup.editor.bus.RedisDocumentBus;
import com.jkbootup.editor.session.SessionRegistry;
import com.jkbootup.editor.session.SessionSettings;
import com.jkbootup.editor.store.DocumentStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.socket.WebSocketExtension;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.support.DefaultHandshakeHandler;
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
        c.setMaxTextMessageBufferSize(256 * 1024);      // 50,000 characters of an update, and room for JSON around them
        c.setMaxSessionIdleTimeout(60_000L);            // the editor sends a ping every 15 seconds
        return c;
    }

    @Bean
    WebSocketConfigurer webSocketConfigurer(EditorSocket socket, EditorProperties p) {
        return new WebSocketConfigurer() {
            @Override
            public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
                registry.addHandler(socket, "/ws").setHandshakeHandler(new Handshake(p.compressMessages())).setAllowedOrigins(p.allowedOrigins().toArray(String[]::new));
            }
        };
    }

    /** Browsers offer to compress messages. Whether the server agrees is a setting, because it is a trade: processor time and memory for bytes. */
    private static final class Handshake extends DefaultHandshakeHandler {
        private final boolean compress;

        Handshake(boolean compress) {
            this.compress = compress;
        }

        @Override
        protected List<WebSocketExtension> filterRequestedExtensions(ServerHttpRequest request, List<WebSocketExtension> requested, List<WebSocketExtension> supported) {
            return compress ? super.filterRequestedExtensions(request, requested, supported) : List.of();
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
