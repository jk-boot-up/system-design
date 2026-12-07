-- Conversations, members and messages. Ordering is per conversation: each message gets the next sequence number inside the
-- transaction that stores it, holding the conversation row lock, so a conversation has a gap-free total order.

CREATE TABLE conversations (
    id          uuid PRIMARY KEY,
    kind        text NOT NULL CHECK (kind IN ('DIRECT','GROUP')),
    title       text,
    direct_key  text UNIQUE,                       -- "userA|userB" (sorted) so a pair of users has exactly one DIRECT conversation
    last_seq    bigint NOT NULL DEFAULT 0,
    created_by  text NOT NULL,
    created_at  timestamptz NOT NULL
);

CREATE TABLE members (
    conversation_id  uuid NOT NULL REFERENCES conversations (id),
    user_id          text NOT NULL,
    joined_at        timestamptz NOT NULL,
    last_read_seq    bigint NOT NULL DEFAULT 0,    -- the read cursor: unread = last_seq - last_read_seq
    PRIMARY KEY (conversation_id, user_id)
);
CREATE INDEX members_by_user ON members (user_id);

CREATE TABLE messages (
    conversation_id  uuid NOT NULL REFERENCES conversations (id),
    seq              bigint NOT NULL,
    id               uuid NOT NULL,
    sender_id        text NOT NULL,
    client_msg_id    text NOT NULL,                -- the sender's own id: a retried send does not create a second message
    body             text NOT NULL,
    created_at       timestamptz NOT NULL,
    PRIMARY KEY (conversation_id, seq),
    UNIQUE (conversation_id, sender_id, client_msg_id)
);
