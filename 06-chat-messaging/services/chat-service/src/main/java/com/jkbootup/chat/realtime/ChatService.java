package com.jkbootup.chat.realtime;

import com.jkbootup.chat.ChatProperties;
import com.jkbootup.chat.store.ChatStore;
import com.jkbootup.chat.store.ChatStore.Message;
import com.jkbootup.chat.store.ChatStore.Sent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** The use cases shared by the WebSocket and REST entry points: store, then fan out to every member's connections on every node. */
@Service
public class ChatService {
    public static class InvalidException extends RuntimeException {
        public final String code;
        public InvalidException(String code, String message) { super(message); this.code = code; }
    }

    private static final Pattern CLIENT_ID = Pattern.compile("[A-Za-z0-9._:-]{1,64}");

    private final ChatStore store;
    private final Fanout fanout;
    private final ChatProperties props;
    private final ObjectMapper json;

    public ChatService(ChatStore store, Fanout fanout, ChatProperties props, ObjectMapper json) {
        this.store = store;
        this.fanout = fanout;
        this.props = props;
        this.json = json;
    }

    public Sent send(String userId, String conversationId, String clientMsgId, String body) {
        if (clientMsgId == null || !CLIENT_ID.matcher(clientMsgId).matches()) throw new InvalidException("INVALID_CLIENT_MSG_ID", "clientMsgId is required (1-64 characters)");
        if (body == null || body.isBlank()) throw new InvalidException("EMPTY_MESSAGE", "the message is empty");
        if (body.length() > props.maxMessageChars()) throw new InvalidException("MESSAGE_TOO_LONG", "at most " + props.maxMessageChars() + " characters");
        validUuid(conversationId);
        Sent sent = store.send(conversationId, userId, clientMsgId, body);
        if (!sent.duplicate()) {
            String payload = json.writeValueAsString(messageFrame(sent.message()));
            for (String member : store.memberIds(conversationId)) fanout.publish(member, payload);
        }
        return sent;
    }

    public long markRead(String userId, String conversationId, long seq) {
        validUuid(conversationId);
        long cursor = store.markRead(conversationId, userId, seq);
        String payload = json.writeValueAsString(Map.of("type", "receipt", "conversationId", conversationId, "userId", userId, "readSeq", cursor));
        for (String member : store.memberIds(conversationId)) if (!member.equals(userId)) fanout.publish(member, payload);
        return cursor;
    }

    /** Typing indicators are ephemeral: fanned out, never stored. */
    public void typing(String userId, String conversationId) {
        validUuid(conversationId);
        if (!store.isMember(conversationId, userId)) throw new ChatStore.NotMemberException();
        String payload = json.writeValueAsString(Map.of("type", "typing", "conversationId", conversationId, "userId", userId));
        for (String member : store.memberIds(conversationId)) if (!member.equals(userId)) fanout.publish(member, payload);
    }

    public static Map<String, Object> messageFrame(Message m) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("type", "message");
        f.put("conversationId", m.conversationId());
        f.put("seq", m.seq());
        f.put("id", m.id());
        f.put("senderId", m.senderId());
        f.put("clientMsgId", m.clientMsgId());
        f.put("body", m.body());
        f.put("createdAt", m.createdAt().toString());
        return f;
    }

    private static void validUuid(String id) {
        try { java.util.UUID.fromString(id); } catch (RuntimeException e) { throw new ChatStore.NotFoundException(); }
    }
}
