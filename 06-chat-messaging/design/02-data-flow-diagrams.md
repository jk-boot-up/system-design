# 02 Data flow diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
| Data | Where | Lifetime |
|---|---|---|
| conversations, members (with `last_read_seq`), messages | PostgreSQL | permanent; archive/partition is an open item |
| `chat:user:{id}` messages | Redis pub/sub | fire and forget (ADR 0002): not stored, not replayed |
| `presence:{id}` | Redis sorted set (connection id → expiry ms) | entries expire in 40 s unless a heartbeat refreshes them |
| connection state, send buffers | node memory | the connection |
Truth is the database; Redis carries only hints that something new exists. A client that misses a hint notices the gap in `seq` (or reconnects) and calls `GET …/messages?afterSeq=N`.
