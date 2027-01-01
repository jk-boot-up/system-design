package com.jkbootup.editor.api;

import com.jkbootup.editor.EditorProperties;
import com.jkbootup.editor.core.MessageBudget;
import com.jkbootup.editor.session.Client;
import com.jkbootup.editor.session.CloseCodes;
import com.jkbootup.editor.session.SessionRegistry;
import com.jkbootup.editor.session.SessionSettings;
import com.jkbootup.editor.session.Wire;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * The connection of one editor. The token comes in the opening message and not in the address, because addresses end up in the logs of every proxy on
 * the way.
 */
@Component
public class EditorSocket extends TextWebSocketHandler implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(EditorSocket.class);
    private static final long HELLO_WITHIN_MS = 5_000;
    /** 50,000 characters of an update, and room for JSON around them. */
    static final int MAX_MESSAGE_CHARS = 256 * 1024;

    private final SessionRegistry sessions;
    private final Tokens tokens;
    private final EditorProperties properties;
    private final MeterRegistry metrics;
    private final String node;
    private final AtomicLong number = new AtomicLong();
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();
    private volatile boolean running;

    public EditorSocket(SessionRegistry sessions, Tokens tokens, EditorProperties properties, MeterRegistry metrics, SessionSettings settings) {
        this.sessions = sessions;
        this.tokens = tokens;
        this.properties = properties;
        this.metrics = metrics;
        this.node = settings.node();
        metrics.gaugeMapSize("editor.connections", java.util.List.of(), connections);
    }

    private final class Connection implements Client {
        final WebSocketSession socket;
        final String id = node + "-" + number.incrementAndGet();
        final OutboundQueue queue = new OutboundQueue(properties.outboundMessages(), properties.outboundChars());
        final MessageBudget budget = new MessageBudget(properties.messagesPerSecond(), properties.messageBurst(), System.currentTimeMillis());
        final long opened = System.currentTimeMillis();
        volatile String user;
        volatile UUID document;
        private StringBuilder parts;        // only while a long message arrives; the container calls one at a time

        Connection(WebSocketSession socket) {
            this.socket = socket;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String user() {
            return user;
        }

        @Override
        public void send(String json) {
            if (queue.offer(json)) return;
            metrics.counter("editor.slow.clients").increment();
            close(CloseCodes.TOO_SLOW, "too far behind; connect again");
        }

        @Override
        public void close(int code, String reason) {
            queue.close();
            Thread.ofVirtual().start(() -> {        // saying goodbye to a client that does not read may take a while
                try {
                    socket.close(new CloseStatus(code, reason));
                } catch (IOException | IllegalStateException e) {
                    log.debug("closing {}: {}", id, e.toString());
                }
            });
        }

        void write() {
            try {
                for (String m = queue.take(); m != null; m = queue.take()) socket.sendMessage(new TextMessage(m));
            } catch (IOException | IllegalStateException e) {
                close(CloseCodes.TRY_AGAIN, "cannot send");
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession socket) {
        Connection c = new Connection(socket);
        connections.put(socket.getId(), c);
        Thread.ofVirtual().name("writer-" + c.id).start(c::write);
        if (!running) c.close(CloseCodes.RESTART, "this server is stopping");
    }

    @Override
    public boolean supportsPartialMessages() {
        return true;
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage message) {
        Connection c = connections.get(socket.getId());
        if (c == null) return;
        String text = message.getPayload();
        if (c.parts != null || !message.isLast()) {
            if (c.parts == null) c.parts = new StringBuilder();
            if (c.parts.length() + text.length() > MAX_MESSAGE_CHARS) {
                c.parts = null;
                c.close(CloseStatus.TOO_BIG_TO_PROCESS.getCode(), "the message is too long");
                return;
            }
            c.parts.append(text);
            if (!message.isLast()) return;
            text = c.parts.toString();
            c.parts = null;
        }
        if (!c.budget.take(System.currentTimeMillis())) {
            metrics.counter("editor.flooding.clients").increment();
            c.close(CloseCodes.TOO_MANY_MESSAGES, "too many messages");
            return;
        }
        try {
            Wire.FromClient m = Wire.parse(text);
            if (m instanceof Wire.FromClient.Hello hello) {
                hello(c, hello);
            } else if (c.document == null) {
                c.close(CloseCodes.NOT_SIGNED_IN, "say hello first");
            } else {
                switch (m) {
                    case Wire.FromClient.Edit(var update) -> sessions.submit(c.document, c, update);
                    case Wire.FromClient.Move(var anchor, var head) -> sessions.move(c.document, c, anchor, head);
                    case Wire.FromClient.Ping() -> sessions.ping(c.document, c);
                    case Wire.FromClient.Hello h -> throw new IllegalStateException();
                }
            }
        } catch (Wire.BadMessageException e) {
            c.close(CloseCodes.BAD_MESSAGE, e.getMessage());
        }
    }

    private void hello(Connection c, Wire.FromClient.Hello hello) {
        if (c.document != null) throw new Wire.BadMessageException("hello was said already");
        String user = tokens.user(hello.token()).orElse(null);
        if (user == null) {
            c.close(CloseCodes.NOT_SIGNED_IN, "the token is not valid");
            return;
        }
        UUID document;
        try {
            document = UUID.fromString(hello.document());
        } catch (IllegalArgumentException e) {
            throw new Wire.BadMessageException("doc must be the id of a document");
        }
        c.user = user;
        c.document = document;
        sessions.join(document, c, hello.seq(), hello.site());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
        Connection c = connections.remove(socket.getId());
        if (c == null) return;
        c.queue.close();
        if (c.document != null) sessions.leave(c.document, c);
        metrics.counter("editor.closed", "code", String.valueOf(status.getCode())).increment();
    }

    @Override
    public void handleTransportError(WebSocketSession socket, Throwable error) {
        log.debug("connection {} broke: {}", socket.getId(), error.toString());
    }

    /** Better to refuse one editor than to run out of memory and lose all of them, who would then all run to the next server. */
    public boolean full() {
        if (connections.size() < properties.maxConnections()) return false;
        metrics.counter("editor.refused.connections").increment();
        return true;
    }

    /** A connection that never says who it is costs memory all the same. */
    @Scheduled(fixedDelay = 1_000)
    void closeSilent() {
        long now = System.currentTimeMillis();
        connections.values().stream().filter(c -> c.document == null && now - c.opened > HELLO_WITHIN_MS)
                .forEach(c -> c.close(CloseCodes.NOT_SIGNED_IN, "no hello in time"));
    }

    // ---------- start and stop ----------

    @Override
    public void start() {
        running = true;
    }

    /** Tells every editor to go elsewhere before the server stops. What they typed and this server did not confirm, they send again there. */
    @Override
    public void stop() {
        running = false;
        connections.values().forEach(c -> c.close(CloseCodes.RESTART, "this server is stopping"));
        long until = System.currentTimeMillis() + 3_000;
        while (!connections.isEmpty() && System.currentTimeMillis() < until) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
