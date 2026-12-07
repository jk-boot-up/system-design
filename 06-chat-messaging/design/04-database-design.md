# 04 Data design
`conversations(id, kind, title, direct_key UNIQUE, last_seq, created_by, created_at)` · `members(conversation_id, user_id, last_read_seq)` PK both, index on `user_id` · `messages(conversation_id, seq, id, sender_id, client_msg_id, body, created_at)` PK `(conversation_id, seq)`, `UNIQUE (conversation_id, sender_id, client_msg_id)`.
`direct_key` = sorted `"a|b"`: one DIRECT conversation per pair, race-safe through the unique index.
Redis: `chat:user:{id}` pub/sub channel; `presence:{id}` sorted set (connection id → expiry ms).
Scale-out: partition `messages` by conversation hash; hot recent messages cached; archive after N months.
