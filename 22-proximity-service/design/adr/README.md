# Decisions

Each record says what else was possible, what it would have cost, and when to choose differently.

| Decision | In one sentence |
|---|---|
| [0001](0001-index-in-the-memory-of-each-node.md) | Each node holds the whole index in memory; the database stays the truth |
| [0002](0002-cells-on-a-curve.md) | Cells on a Hilbert curve serve, not geohash and not a quadtree |
| [0003](0003-stop-when-enough.md) | At most 16 cells for a circle, and stop when enough places are found |
| [0004](0004-changes-by-transaction-horizon.md) | Nodes follow the table by the oldest running transaction |
| [0005](0005-cache-details-by-version.md) | Cache the details by id and version, not the searches |
| [0006](0006-one-channel-for-each-person.md) | A pub/sub channel for each person |
| [0007](0007-latest-state-over-websocket.md) | A WebSocket that carries the latest state and may skip |
| [0008](0008-privacy-by-snapping-and-epochs.md) | Snapped positions, a setting with an epoch, off by default |
| [0009](0009-two-services.md) | Places and friends are two services |
