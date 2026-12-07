package com.jkbootup.chat.store;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/** Conversations, membership, the ordered message log and read cursors. */
@Repository
public class ChatStore {
    public record Message(String conversationId, long seq, String id, String senderId, String clientMsgId, String body, Instant createdAt) {}

    public record Sent(Message message, boolean duplicate) {}

    public record ConversationSummary(String id, String kind, String title, long lastSeq, long lastReadSeq, long unread) {}

    public static class NotMemberException extends RuntimeException {
        public NotMemberException() { super("not a member of this conversation"); }
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException() { super("no such conversation"); }
    }

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ChatStore(JdbcClient db, TransactionTemplate tx, Clock clock) {
        this.db = db;
        this.tx = tx;
        this.clock = clock;
    }

    /** Creates a conversation; for DIRECT returns the existing one if the pair already has it. @return {id, created?} */
    public record Created(String id, boolean created) {}

    public Created createConversation(String kind, String title, String creator, List<String> members) {
        String id = UUID.randomUUID().toString();
        Instant now = clock.instant();
        String directKey = null;
        if (kind.equals("DIRECT")) {
            directKey = members.stream().sorted().reduce((a, b) -> a + "|" + b).orElseThrow();
            Optional<String> existing = db.sql("SELECT id FROM conversations WHERE direct_key = :k").param("k", directKey).query(String.class).optional();
            if (existing.isPresent()) return new Created(existing.get(), false);
        }
        final String key = directKey;
        try {
            tx.executeWithoutResult(s -> {
                db.sql("INSERT INTO conversations (id, kind, title, direct_key, created_by, created_at) VALUES (:id::uuid, :k, :t, :dk, :c, :now)")
                        .param("id", id).param("k", kind).param("t", title).param("dk", key).param("c", creator).param("now", Timestamp.from(now)).update();
                for (String m : members) db.sql("INSERT INTO members (conversation_id, user_id, joined_at) VALUES (:c::uuid, :u, :now)").param("c", id).param("u", m).param("now", Timestamp.from(now)).update();
            });
            return new Created(id, true);
        } catch (org.springframework.dao.DuplicateKeyException race) {
            return new Created(db.sql("SELECT id FROM conversations WHERE direct_key = :k").param("k", key).query(String.class).single(), false);
        }
    }

    public List<String> memberIds(String conversationId) {
        return db.sql("SELECT user_id FROM members WHERE conversation_id = :c::uuid ORDER BY user_id").param("c", conversationId).query(String.class).list();
    }

    public boolean isMember(String conversationId, String userId) {
        return db.sql("SELECT count(*) FROM members WHERE conversation_id = :c::uuid AND user_id = :u").param("c", conversationId).param("u", userId).query(Integer.class).single() == 1;
    }

    /**
     * Stores a message with the next sequence number. The conversation row is locked first, so concurrent senders queue up and each
     * gets the next number: gap-free, strictly increasing. A repeated (sender, clientMsgId) returns the original message instead of a new one.
     */
    public Sent send(String conversationId, String senderId, String clientMsgId, String body) {
        Sent sent = tx.execute(s -> {
            Long last = db.sql("SELECT last_seq FROM conversations WHERE id = :c::uuid FOR UPDATE").param("c", conversationId).query(Long.class).optional().orElseThrow(NotFoundException::new);
            if (!isMember(conversationId, senderId)) throw new NotMemberException();
            Optional<Message> dup = db.sql("SELECT * FROM messages WHERE conversation_id = :c::uuid AND sender_id = :s AND client_msg_id = :m")
                    .param("c", conversationId).param("s", senderId).param("m", clientMsgId).query((rs, i) -> message(rs)).optional();
            if (dup.isPresent()) return new Sent(dup.get(), true);
            long seq = last + 1;
            Instant now = clock.instant();
            String id = UUID.randomUUID().toString();
            db.sql("INSERT INTO messages (conversation_id, seq, id, sender_id, client_msg_id, body, created_at) VALUES (:c::uuid, :seq, :id::uuid, :s, :m, :b, :now)")
                    .param("c", conversationId).param("seq", seq).param("id", id).param("s", senderId).param("m", clientMsgId).param("b", body).param("now", Timestamp.from(now)).update();
            db.sql("UPDATE conversations SET last_seq = :seq WHERE id = :c::uuid").param("seq", seq).param("c", conversationId).update();
            // the sender has by definition read up to their own message
            db.sql("UPDATE members SET last_read_seq = GREATEST(last_read_seq, :seq) WHERE conversation_id = :c::uuid AND user_id = :s").param("seq", seq).param("c", conversationId).param("s", senderId).update();
            return new Sent(new Message(conversationId, seq, id, senderId, clientMsgId, body, now), false);
        });
        return sent;
    }

    private static Message message(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Message(rs.getString("conversation_id"), rs.getLong("seq"), rs.getString("id"), rs.getString("sender_id"), rs.getString("client_msg_id"), rs.getString("body"), rs.getTimestamp("created_at").toInstant());
    }

    /** Messages after {@code afterSeq}, oldest first: how a client catches up after being offline or noticing a gap. */
    public List<Message> messagesAfter(String conversationId, long afterSeq, int limit) {
        return db.sql("SELECT * FROM messages WHERE conversation_id = :c::uuid AND seq > :a ORDER BY seq LIMIT :l").param("c", conversationId).param("a", afterSeq).param("l", limit).query((rs, i) -> message(rs)).list();
    }

    /** Moves the read cursor forward (never backward, never beyond the last message). @return the new cursor */
    public long markRead(String conversationId, String userId, long seq) {
        return db.sql("""
                UPDATE members m SET last_read_seq = GREATEST(m.last_read_seq, LEAST(:seq, c.last_seq))
                FROM conversations c WHERE c.id = m.conversation_id AND m.conversation_id = :c::uuid AND m.user_id = :u
                RETURNING m.last_read_seq
                """).param("seq", seq).param("c", conversationId).param("u", userId).query(Long.class).optional().orElseThrow(NotMemberException::new);
    }

    public List<ConversationSummary> conversationsOf(String userId) {
        return db.sql("""
                SELECT c.id, c.kind, c.title, c.last_seq, m.last_read_seq FROM members m JOIN conversations c ON c.id = m.conversation_id
                WHERE m.user_id = :u ORDER BY c.last_seq DESC, c.created_at DESC LIMIT 200
                """).param("u", userId).query((rs, i) -> new ConversationSummary(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5), rs.getLong(4) - rs.getLong(5))).list();
    }

    public List<String> conversationIdsOf(String userId) {
        return new ArrayList<>(db.sql("SELECT conversation_id FROM members WHERE user_id = :u").param("u", userId).query(String.class).list());
    }
}
