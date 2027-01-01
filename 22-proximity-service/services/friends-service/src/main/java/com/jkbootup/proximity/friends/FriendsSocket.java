package com.jkbootup.proximity.friends;

import com.jkbootup.proximity.friends.core.Geo;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The WebSocket protocol. The app speaks first: {@code {"type":"hello","token":"…"}}, then {@code {"type":"position","lat":…,"lng":…}} as often as it
 * likes. The token is in a message and not in the address, because addresses end up in the logs of every proxy on the way.
 */
@Component
class FriendsSocket extends TextWebSocketHandler implements SmartLifecycle {
    static final CloseStatus NOT_SIGNED_IN = new CloseStatus(4401, "a valid token is required first"), BAD_MESSAGE = new CloseStatus(4400, "message not understood"),
        TRY_AGAIN = new CloseStatus(1013, "try again shortly"), RESTARTING = new CloseStatus(1012, "this node is stopping; connect again");
    private static final Logger log = LoggerFactory.getLogger(FriendsSocket.class);
    private static final String CONNECTION = "connection";

    private final Hub hub;
    private final Tokens tokens;
    private final JsonMapper json;
    private final FriendsProperties props;
    private final Set<WebSocketSession> open = ConcurrentHashMap.newKeySet();
    private volatile boolean running;

    FriendsSocket(Hub hub, Tokens tokens, JsonMapper json, FriendsProperties props) {
        this.hub = hub;
        this.tokens = tokens;
        this.json = json;
        this.props = props;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession s) {
        s.setTextMessageSizeLimit(1_024);
        open.add(s);
        Thread.ofVirtual().name("hello-timeout").start(() -> {
            try { Thread.sleep(props.helloTimeout()); } catch (InterruptedException e) { return; }
            if (!s.getAttributes().containsKey(CONNECTION)) close(s, NOT_SIGNED_IN);
        });
    }

    boolean full() { return open.size() >= props.maxConnections(); }

    /** The container calls this for one message of a session at a time. */
    @Override
    protected void handleTextMessage(WebSocketSession s, TextMessage message) {
        try {
            JsonNode m = json.readTree(message.getPayload());
            Hub.Connection c = (Hub.Connection) s.getAttributes().get(CONNECTION);
            String type = m.path("type").asString("");
            if (c == null) {
                if (type.equals("hello")) hello(s, m.path("token").asString("")); else close(s, NOT_SIGNED_IN);
            } else if (type.equals("position") && m.path("lat").isNumber() && m.path("lng").isNumber()) {
                hub.moved(c, new Geo.Spot(m.path("lat").asDouble(), m.path("lng").asDouble()));
            } else close(s, BAD_MESSAGE);
        } catch (JacksonException | IllegalArgumentException e) {
            close(s, BAD_MESSAGE);
        } catch (RuntimeException e) {
            log.warn("a connection is closed after a failure", e);
            close(s, TRY_AGAIN);
        }
    }

    private void hello(WebSocketSession s, String token) {
        var user = tokens.verify(token);
        if (user.isEmpty()) { close(s, NOT_SIGNED_IN); return; }
        Hub.Connection c = hub.connect(user.get());
        s.getAttributes().put(CONNECTION, c);
        if (!open.contains(s)) { hub.disconnect(c); return; }             // closed while we were reading the database
        // One virtual thread for each connection writes: a phone that reads slowly holds up itself and nobody else.
        Thread.ofVirtual().name("writer").start(() -> {
            try {
                for (String m = c.outbox.take(); m != null; m = c.outbox.take()) s.sendMessage(new TextMessage(m));
            } catch (IOException | IllegalStateException e) {
                close(s, CloseStatus.SESSION_NOT_RELIABLE);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    @Override
    public void afterConnectionClosed(WebSocketSession s, CloseStatus status) {
        open.remove(s);
        if (s.getAttributes().get(CONNECTION) instanceof Hub.Connection c) hub.disconnect(c);
    }

    private static void close(WebSocketSession s, CloseStatus why) {
        try { s.close(why); } catch (IOException | IllegalStateException e) { log.debug("closing a connection that is already broken", e); }
    }

    // ---- stopping: say goodbye with a reason, so that the apps connect to another node instead of waiting for a timeout ----

    @Override public void start() { running = true; }

    @Override public void stop() {
        running = false;
        log.info("closing {} connections", open.size());
        for (WebSocketSession s : open) close(s, RESTARTING);
    }

    @Override public boolean isRunning() { return running; }

    /** Later than everything else at the start, hence earlier than the web server at the stop. */
    @Override public int getPhase() { return Integer.MAX_VALUE; }
}
