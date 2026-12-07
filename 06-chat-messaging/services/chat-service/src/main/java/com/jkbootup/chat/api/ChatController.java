package com.jkbootup.chat.api;

import com.jkbootup.chat.ChatProperties;
import com.jkbootup.chat.core.TokenService;
import com.jkbootup.chat.realtime.ChatService;
import com.jkbootup.chat.realtime.Presence;
import com.jkbootup.chat.store.ChatStore;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class ChatController {
    record TokenRequest(String userId) {}
    record CreateConversation(String kind, String title, List<String> members) {}
    record SendBody(String clientMsgId, String body) {}
    record ReadBody(long seq) {}

    static class ApiException extends RuntimeException {
        final int status;
        final String code;
        ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    }

    private final TokenService tokens;
    private final ChatStore store;
    private final ChatService chat;
    private final Presence presence;
    private final ChatProperties props;

    ChatController(TokenService tokens, ChatStore store, ChatService chat, Presence presence, ChatProperties props) {
        this.tokens = tokens;
        this.store = store;
        this.chat = chat;
        this.presence = presence;
        this.props = props;
    }

    private String user(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        return tokens.verify(h != null && h.startsWith("Bearer ") ? h.substring(7).strip() : null).orElseThrow(() -> new ApiException(401, "UNAUTHENTICATED", "a valid bearer token is required"));
    }

    /** Development only (chat.dev-tokens): stands in for the identity provider. */
    @PostMapping("/dev/token")
    Map<String, String> devToken(@RequestBody TokenRequest r) {
        if (!props.devTokens()) throw new ApiException(404, "NOT_FOUND", "not found");
        if (r.userId() == null || !TokenService.USER.matcher(r.userId()).matches()) throw new ApiException(400, "INVALID_USER", "userId is 1-64 characters of A-Z a-z 0-9 . _ @ -");
        return Map.of("token", tokens.issue(r.userId()));
    }

    @PostMapping("/conversations")
    ResponseEntity<Map<String, Object>> create(HttpServletRequest req, @RequestBody CreateConversation c) {
        String me = user(req);
        String kind = c.kind() == null ? "" : c.kind();
        var members = new LinkedHashSet<String>();
        members.add(me);
        if (c.members() != null) for (String m : c.members()) {
            if (m == null || !TokenService.USER.matcher(m).matches()) throw new ApiException(400, "INVALID_MEMBER", "member ids are 1-64 characters");
            members.add(m);
        }
        if (kind.equals("DIRECT") && members.size() != 2) throw new ApiException(400, "INVALID_MEMBERS", "a DIRECT conversation is between you and exactly one other user");
        if (kind.equals("GROUP") && (members.size() < 2 || members.size() > props.maxGroupMembers())) throw new ApiException(400, "INVALID_MEMBERS", "a GROUP has 2.." + props.maxGroupMembers() + " members");
        if (!kind.equals("DIRECT") && !kind.equals("GROUP")) throw new ApiException(400, "INVALID_KIND", "kind is DIRECT or GROUP");
        var created = store.createConversation(kind, c.title(), me, new ArrayList<>(members));
        return ResponseEntity.status(created.created() ? HttpStatus.CREATED : HttpStatus.OK).location(URI.create("/api/v1/conversations/" + created.id()))
                .body(Map.of("id", created.id(), "kind", kind, "members", store.memberIds(created.id())));
    }

    @GetMapping("/conversations")
    List<ChatStore.ConversationSummary> mine(HttpServletRequest req) { return store.conversationsOf(user(req)); }

    @GetMapping("/conversations/{id}/messages")
    Map<String, Object> messages(HttpServletRequest req, @PathVariable String id, @RequestParam(defaultValue = "0") long afterSeq, @RequestParam(defaultValue = "100") int limit) {
        String me = user(req);
        requireMember(id, me);
        var messages = store.messagesAfter(id, Math.max(0, afterSeq), Math.max(1, Math.min(limit, 500)));
        return Map.of("conversationId", id, "messages", messages);
    }

    /** REST fallback for sending (same semantics as the WebSocket frame, including idempotency by clientMsgId). */
    @PostMapping("/conversations/{id}/messages")
    ResponseEntity<ChatStore.Message> send(HttpServletRequest req, @PathVariable String id, @RequestBody SendBody b) {
        var sent = chat.send(user(req), id, b.clientMsgId(), b.body());
        return ResponseEntity.status(sent.duplicate() ? HttpStatus.OK : HttpStatus.CREATED).body(sent.message());
    }

    @PostMapping("/conversations/{id}/read")
    Map<String, Object> read(HttpServletRequest req, @PathVariable String id, @RequestBody ReadBody b) {
        return Map.of("readSeq", chat.markRead(user(req), id, b.seq()));
    }

    @GetMapping("/presence")
    Map<String, Boolean> presence(HttpServletRequest req, @RequestParam List<String> userIds) {
        user(req);
        if (userIds.size() > 100) throw new ApiException(400, "TOO_MANY_USERS", "at most 100 users per request");
        return presence.online(userIds);
    }

    private void requireMember(String conversationId, String me) {
        try { java.util.UUID.fromString(conversationId); } catch (IllegalArgumentException e) { throw new ChatStore.NotFoundException(); }
        if (!store.isMember(conversationId, me)) throw new ChatStore.NotMemberException();
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) { return problem(e.status, e.code, e.getMessage()); }

    @ExceptionHandler(ChatService.InvalidException.class)
    ResponseEntity<ProblemDetail> invalid(ChatService.InvalidException e) { return problem(400, e.code, e.getMessage()); }

    @ExceptionHandler(ChatStore.NotMemberException.class)
    ResponseEntity<ProblemDetail> notMember(ChatStore.NotMemberException e) { return problem(403, "NOT_A_MEMBER", e.getMessage()); }

    @ExceptionHandler(ChatStore.NotFoundException.class)
    ResponseEntity<ProblemDetail> notFound(ChatStore.NotFoundException e) { return problem(404, "CONVERSATION_NOT_FOUND", e.getMessage()); }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(Exception e) { return problem(400, "INVALID_REQUEST", "the request body is missing or not valid JSON for this endpoint"); }

    private static ResponseEntity<ProblemDetail> problem(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setTitle(code);
        p.setProperty("code", code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(p);
    }
}
