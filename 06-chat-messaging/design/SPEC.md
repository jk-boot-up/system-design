# Chat and messaging: specification
| | |
|---|---|
| Status | Draft 1 |
| Scope | 1:1 and group real-time messaging with history, receipts and presence |
| Stack | Java 25, Spring Boot 4.2 (WebSocket), PostgreSQL 19, Redis 8 |

## 1. Requirements
| ID | Requirement |
|---|---|
| F1 | Send and receive text messages in real time in direct (exactly 2 members, one per pair) and group (2–200) conversations. |
| F2 | **Ordering:** every conversation has a gap-free, strictly increasing sequence number; all members see the same order. |
| F3 | **Idempotent send:** a sender's `clientMsgId` is unique within a conversation; a retry returns the original message and is not redelivered. |
| F4 | Delivery to all of a user's connected devices, on whichever node they are connected to. |
| F5 | Offline catch-up: `GET messages?afterSeq=N`; a client that sees a gap in `seq` fetches it. |
| F6 | Read cursors per member; unread count; read receipts to other members. |
| F7 | Typing indicators (ephemeral) and presence (online/offline, expiring). |
| N1 | A stored message is never lost by a node or Redis failure; live delivery is best-effort and repaired by sync. |
| N2 | Nodes are stateless; scale by adding nodes. |
| N3 | One slow client cannot stall others: bounded send buffer, then disconnect. |
| N4 | A client cannot flood: token bucket per connection (20 frames/s, burst 40). |
| N5 | Design target: 1 M concurrent connections, 100 k messages/s (see 14: not measured). |

## 2. Protocol (WebSocket, JSON text frames; `ws://host/ws?token=…`)
Client → server: `send {conversationId, clientMsgId, body}` · `read {conversationId, seq}` · `typing {conversationId}` · `ping`.
Server → client: `ack {clientMsgId, conversationId, seq, messageId, createdAt, duplicate}` · `message {conversationId, seq, id, senderId, clientMsgId, body, createdAt}` · `receipt {conversationId, userId, readSeq}` · `typing {conversationId, userId}` · `pong` · `error {code, clientMsgId?}`.
Any inbound frame is a presence heartbeat; clients should `ping` at least every 15 s.

## 3. Capacity
1 M connections × ~20 KB of heap and buffers ≈ 20 GB: with 50 k connections per node, 20 nodes. Messages: 100 k/s × (members, avg 5) = 500 k fan-out publishes/s; Redis handles ~1 M simple ops/s per instance, so shard Redis by user hash beyond that. Storage: 100 k msg/s × 200 B = 20 MB/s = 1.7 TB/day: shard `messages` by `conversation_id` and archive (open). Each send takes the conversation row lock briefly; a hot conversation is limited by one transaction at a time (~1–3 k msgs/s per conversation, far above human chat).

## 4. Architecture
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>
**Send path.** frame → rate limit → `ChatService.send` → transaction: lock conversation row (`FOR UPDATE`), check membership, check `clientMsgId`, `seq = last_seq + 1`, insert, update → commit → `ack` to the sender → publish the message to `chat:user:{member}` for every member → each node holding a connection of that member delivers it.
**Why a row lock.** It makes the order total and gap-free without a sequence generator per conversation; contention only exists within one conversation.
**Fan-out.** A node subscribes to a user's Redis channel only while that user is connected to it; cost is proportional to recipients.
**Presence.** Sorted set per user: connection id → expiry; heartbeat refreshes; close removes; a dead node's users expire by TTL.
**Backpressure.** `ConcurrentWebSocketSessionDecorator`: 5 s send limit and 512 KiB buffer; beyond that the connection is closed and the client reconnects and syncs.

## 5. Failure modes
| Failure | Behaviour |
|---|---|
| Redis down | sends still stored and acknowledged; live delivery stops; clients sync after reconnect; presence unavailable (API 5xx) |
| Node dies | its clients reconnect to another node (any node serves any user); presence entries expire after 40 s |
| PostgreSQL down | sends fail with an `error` frame (`INTERNAL`); nothing is acknowledged that was not stored |
| Missed pub/sub event | client notices a `seq` gap and syncs |
| Client retries a send | same `seq`, `duplicate:true`, not redelivered |

## 6. Security
Token required for REST and WebSocket; membership checked on every read and write; messages limited to 4,000 characters; frames to 32 KiB; flooding limited per connection. Open: real identity provider, end-to-end encryption, abuse reporting, message retention policy.
