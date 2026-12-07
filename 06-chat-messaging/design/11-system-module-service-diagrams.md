# 11 System, module and service diagrams

Names are the names in the code (`services/chat-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

Nodes are identical and stateless between connections; any node can serve any user, so no sticky routing is needed. PostgreSQL is the truth for messages, Redis only carries live fan-out and presence ([ADR 0002](adr/0002-redis-fanout-best-effort.md), [ADR 0003](adr/0003-presence-ttl.md)).

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

`Hub` holds this node's connections and cuts off a consumer whose outbound buffer is full ([ADR 0006](adr/0006-disconnect-slow-consumers.md)).

## 11.3 Key flow: a message from A to B on another node

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--key-flow-a-message-from-a-to-b-on-another-node.dark.svg">
  <img alt="Key flow: a message from A to B on another node diagram" src="diagrams/system-module-service-diagrams--key-flow-a-message-from-a-to-b-on-another-node.light.svg">
</picture>

If B is offline or the Redis message is lost, B catches up from its read cursor by sequence number.
