package com.jkbootup.chat.realtime;

import com.jkbootup.chat.ChatProperties;
import com.jkbootup.chat.core.TokenService;
import java.util.Map;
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
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableWebSocket
class WebSocketConfig implements WebSocketConfigurer {
    private final Hub hub;
    private final Presence presence;
    private final ChatService chat;
    private final ObjectMapper json;
    private final ChatProperties props;
    private final TokenService tokens;

    WebSocketConfig(Hub hub, Presence presence, ChatService chat, ObjectMapper json, ChatProperties props, TokenService tokens) {
        this.hub = hub;
        this.presence = presence;
        this.chat = chat;
        this.json = json;
        this.props = props;
        this.tokens = tokens;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(new ChatSocketHandler(hub, presence, chat, json, props), "/ws").addInterceptors(new AuthInterceptor(tokens)).setAllowedOriginPatterns("*");
    }

    /** Browsers cannot set headers on a WebSocket, so the short-lived token travels in the query string: access logs must not record it (ADR 0005). */
    static final class AuthInterceptor implements HandshakeInterceptor {
        private final TokenService tokens;

        AuthInterceptor(TokenService tokens) { this.tokens = tokens; }

        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler, Map<String, Object> attributes) {
            String token = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("token");
            var user = tokens.verify(token);
            if (user.isEmpty()) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            attributes.put("userId", user.get());
            return true;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler, Exception exception) {}
    }

    @Bean
    ServletServerContainerFactoryBean webSocketContainer() {
        var c = new ServletServerContainerFactoryBean();
        c.setMaxTextMessageBufferSize(32 * 1024);              // a frame is at most 32 KiB: a message body is capped at 4,000 characters
        c.setMaxSessionIdleTimeout(120_000L);
        return c;
    }


}
