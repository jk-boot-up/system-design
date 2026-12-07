# Chat and messaging

Real-time messaging over WebSockets: direct and group conversations, a gap-free per-conversation order, idempotent sends, delivery to every
device on every node (Redis fan-out), offline catch-up, read cursors and receipts, typing indicators, presence with automatic expiry.
Java 25, Spring Boot 4.2, PostgreSQL 19, Redis 8.

| Read | |
|---|---|
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | Done/open, tools |
| [Specification](design/SPEC.md) · [Design documents](design/README.md) | Requirements, protocol, flows, ADRs |

```
06-chat-messaging/
├─ design/
├─ services/chat-service/    WebSocket + REST, stateless nodes; state in PostgreSQL and Redis
├─ deploy/compose            PostgreSQL, Redis, two chat nodes (project "chat")
├─ deploy/k8s                Deployment, overlays, network policy
└─ tests/e2e/ChatSmoke.java  Alice on node 1 chats with Bob on node 2 (java tests/e2e/ChatSmoke.java)
```
Ports 19600–19699: PostgreSQL 19632, Redis 19679, nodes 19681 and 19682.
