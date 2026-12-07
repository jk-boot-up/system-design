# 10 Event and message catalogue (WebSocket protocol and fan-out)
JSON text frames. Any inbound frame is a presence heartbeat; clients ping at least every 15 s.
| Direction | Type | Fields | Notes |
|---|---|---|---|
| client → server | `send` | `conversationId, clientMsgId, body` | `clientMsgId` makes the send idempotent |
| client → server | `read` | `conversationId, seq` | cursor never moves back |
| client → server | `typing` | `conversationId` | ephemeral, never stored |
| client → server | `ping` | – | answered by `pong` |
| server → client | `ack` | `clientMsgId, conversationId, seq, messageId, createdAt, duplicate` | sent only to the sender, after commit |
| server → client | `message` | `conversationId, seq, id, senderId, clientMsgId, body, createdAt` | to every member's devices (the sender's other devices too) |
| server → client | `receipt` | `conversationId, userId, readSeq` | |
| server → client | `typing` | `conversationId, userId` | |
| server → client | `error` | `code, clientMsgId?` | `RATE_LIMITED`, `INVALID_*`, `NOT_A_MEMBER`, `INTERNAL` |
| node → node | Redis pub/sub `chat:user:{id}` | the server → client frame | at most once, no replay (ADR 0002) |
Ordering: `seq` is gap-free and strictly increasing per conversation; a client that sees `seq` jump syncs the gap through REST. Delivery guarantee: a message that was acknowledged is never lost; live delivery may be missed and is repaired by sync.
