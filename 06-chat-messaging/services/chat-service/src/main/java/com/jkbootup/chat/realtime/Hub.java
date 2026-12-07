package com.jkbootup.chat.realtime;

import com.jkbootup.chat.ChatProperties;
import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

/**
 * The connections held by this node. Each socket is wrapped so concurrent senders are serialised and a slow consumer is cut off after
 * a time limit or buffer limit instead of blocking everyone else (backpressure by disconnecting: the client reconnects and syncs).
 */
@Component
public class Hub {
    private static final Logger log = LoggerFactory.getLogger(Hub.class);

    private final Map<String, Set<WebSocketSession>> byUser = new ConcurrentHashMap<>();
    private final Fanout fanout;
    private final ChatProperties props;

    public Hub(Fanout fanout, ChatProperties props) {
        this.fanout = fanout;
        this.props = props;
    }

    /** @return the session to use for sending (the decorated one) */
    public WebSocketSession register(String userId, WebSocketSession raw) {
        var session = new ConcurrentWebSocketSessionDecorator(raw, (int) props.sendTimeout().toMillis(), props.sendBufferBytes());
        synchronized (byUser) {
            var set = byUser.computeIfAbsent(userId, u -> new CopyOnWriteArraySet<>());
            if (set.isEmpty()) fanout.subscribe(userId);
            set.add(session);
        }
        return session;
    }

    public void unregister(String userId, WebSocketSession session) {
        synchronized (byUser) {
            var set = byUser.get(userId);
            if (set == null) return;
            set.remove(session);
            if (set.isEmpty()) {
                byUser.remove(userId);
                fanout.unsubscribe(userId);
            }
        }
    }

    /** Called when the fan-out delivers a payload for a user who has at least one connection here. */
    public void deliverLocal(String userId, String payload) {
        Collection<WebSocketSession> sessions = byUser.getOrDefault(userId, Set.of());
        for (WebSocketSession s : List.copyOf(sessions)) {
            try {
                if (s.isOpen()) s.sendMessage(new TextMessage(payload));
            } catch (IOException | RuntimeException e) {
                log.debug("dropping connection of {}: {}", userId, e.toString());
                try { s.close(CloseStatus.SESSION_NOT_RELIABLE); } catch (IOException ignored) { }
            }
        }
    }

    public int connections() {
        return byUser.values().stream().mapToInt(Set::size).sum();
    }
}
