package com.jkbootup.chat.realtime;

import com.jkbootup.chat.ChatProperties;
import com.jkbootup.chat.core.FrameLimiter;
import com.jkbootup.chat.store.ChatStore;
import java.io.IOException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * One WebSocket per device. Client frames: send, read, typing, ping. Server frames: ack, message, receipt, typing, pong, error.
 * Any inbound frame counts as a heartbeat for presence. Frames are size-limited by the container (see WebSocketConfig).
 */
public class ChatSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(ChatSocketHandler.class);
    private static final String SENDER = "sender", LIMITER = "limiter", USER = "userId";

    private final Hub hub;
    private final Presence presence;
    private final ChatService chat;
    private final ObjectMapper json;

    public ChatSocketHandler(Hub hub, Presence presence, ChatService chat, ObjectMapper json, ChatProperties props) {
        this.hub = hub;
        this.presence = presence;
        this.chat = chat;
        this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        String user = (String) raw.getAttributes().get(USER);
        raw.getAttributes().put(SENDER, hub.register(user, raw));
        raw.getAttributes().put(LIMITER, new FrameLimiter(20, 40, System.nanoTime()));
        presence.heartbeat(user, raw.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage text) throws IOException {
        String user = (String) raw.getAttributes().get(USER);
        WebSocketSession out = (WebSocketSession) raw.getAttributes().get(SENDER);
        presence.heartbeat(user, raw.getId());
        JsonNode frame;
        try {
            frame = json.readTree(text.getPayload());
        } catch (RuntimeException e) {
            reply(out, Map.of("type", "error", "code", "INVALID_FRAME"));
            return;
        }
        String type = frame.path("type").asString("");
        String clientMsgId = frame.path("clientMsgId").asString(null);
        if (!((FrameLimiter) raw.getAttributes().get(LIMITER)).tryAcquire(System.nanoTime()) && !type.equals("ping")) {
            reply(out, errorFrame("RATE_LIMITED", clientMsgId));
            return;
        }
        try {
            switch (type) {
                case "send" -> {
                    var sent = chat.send(user, frame.path("conversationId").asString(""), clientMsgId, frame.path("body").asString(null));
                    reply(out, Map.of("type", "ack", "clientMsgId", sent.message().clientMsgId(), "conversationId", sent.message().conversationId(),
                            "seq", sent.message().seq(), "messageId", sent.message().id(), "createdAt", sent.message().createdAt().toString(), "duplicate", sent.duplicate()));
                }
                case "read" -> chat.markRead(user, frame.path("conversationId").asString(""), frame.path("seq").asLong(0));
                case "typing" -> chat.typing(user, frame.path("conversationId").asString(""));
                case "ping" -> reply(out, Map.of("type", "pong"));
                default -> reply(out, errorFrame("UNKNOWN_FRAME", clientMsgId));
            }
        } catch (ChatService.InvalidException e) {
            reply(out, errorFrame(e.code, clientMsgId));
        } catch (ChatStore.NotMemberException e) {
            reply(out, errorFrame("NOT_A_MEMBER", clientMsgId));
        } catch (ChatStore.NotFoundException e) {
            reply(out, errorFrame("CONVERSATION_NOT_FOUND", clientMsgId));
        } catch (RuntimeException e) {
            log.error("frame failed", e);
            reply(out, errorFrame("INTERNAL", clientMsgId));
        }
    }

    private static Map<String, Object> errorFrame(String code, String clientMsgId) {
        return clientMsgId == null ? Map.of("type", "error", "code", code) : Map.of("type", "error", "code", code, "clientMsgId", clientMsgId);
    }

    private void reply(WebSocketSession out, Map<String, ?> frame) throws IOException {
        out.sendMessage(new TextMessage(json.writeValueAsString(frame)));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        String user = (String) raw.getAttributes().get(USER);
        Object out = raw.getAttributes().get(SENDER);
        if (out != null) hub.unregister(user, (WebSocketSession) out);
        presence.disconnect(user, raw.getId());
    }
}
