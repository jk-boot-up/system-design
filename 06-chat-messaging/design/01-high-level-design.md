# 01 High-level design
One stateless deployable. State: PostgreSQL (conversations, members, messages, cursors) and Redis (fan-out channels, presence). Any node serves any user, so load balancing needs no stickiness; the ingress must support WebSocket upgrades and long idle timeouts (>120 s), and nodes drain on shutdown (60 s grace). Scale on connection count.
