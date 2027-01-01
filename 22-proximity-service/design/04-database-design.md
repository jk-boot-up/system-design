# Database design

## Places

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--places.dark.svg">
  <img alt="Places diagram" src="diagrams/database-design--places.light.svg">
</picture>

One table. What is unusual about it:

- **`location` is computed by the database.** If the application wrote both `lat`/`lng` and `location`, they would differ one day.
- **`geography`, not `geometry`.** `geometry` in degrees thinks that a degree is the same everywhere and that 179.9 and −179.9 are far apart. `geography` measures on the globe in metres.
- **`changed_by_tx`** is set by a trigger, not by the application. Nodes read "changes since" with it ([decision 0004](adr/0004-changes-by-transaction-horizon.md)). It has the type `xid8`, 64 bits, which does not wrap around.
- **`deleted`** instead of `DELETE`, which a trigger refuses. A row that is gone cannot tell the nodes that it is gone. A yearly job may remove rows that were deleted more than a week ago, with the trigger switched
  off; every node that runs has seen them by then.
- **`idempotency_key`** has the owner in front, so one owner cannot find out about another's keys.

| Index | For |
|---|---|
| Primary key on `id` | Details of the places a search found |
| GiST on `location WHERE NOT deleted` | The comparison with PostGIS and searches in SQL by people |
| B-tree on `changed_by_tx` | The feed: each poll reads a few rows from the end |
| Unique on `idempotency_key` | Decides which of two equal requests is the one that adds |

### The queries that matter

```sql
-- The feed, twice a second on each node. One statement, so the horizon and the rows come from one snapshot.
WITH h AS MATERIALIZED (SELECT pg_snapshot_xmin(pg_current_snapshot()) AS x)
SELECT h.x, p.id, p.lat, p.lng, p.category, p.version, p.deleted
FROM h LEFT JOIN places p ON p.changed_by_tx >= :last AND p.changed_by_tx < h.x;

-- A change by the owner: the condition is the lock. No row comes back when somebody was faster.
UPDATE places SET name = …, lat = …, lng = … WHERE id = :id AND version = :seen AND owner = :me AND NOT deleted RETURNING *;
```

### Replicas

Writes and "show me what I just saved" (`GET /places/{id}`) go to the primary. The feed and the details can come from replicas. The feed is right on a replica because the horizon exists there too; `ReplicaIT`
proves it with streaming replication. If a node moves from a fast replica to one that is behind, the horizon could go backwards; the node keeps the larger one, so it only waits.

A detail can be older or newer than the index of the node. It is stored in the cache under the version *of the row that was read*, so it is right for that version in both cases.

## Friends

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--friends.dark.svg">
  <img alt="Friends diagram" src="diagrams/database-design--friends.light.svg">
</picture>

A row in `friend_links` is a wish of one side. Friends are two people with both rows, found by a join of the table with itself over the primary key. One table and no status column: there is no "pending" that could
disagree with the other side.

There is no table of positions. This is a decision and not something missing: data that is not kept cannot be stolen, sold or subpoenaed.

## Redis

| Key | Type | Content | Lifetime |
|---|---|---|---|
| `place:{id}:v{version}` | string | The place as JSON | 30 minutes |
| `loc:{user}` with braces | hash | `epoch`, `at`, `body` with the shared position | 120 s; 1 hour for the epoch alone |

Channels: `loc:<user>` for positions, `friends-control` for "read this person again". The braces in the key are a hash tag: on a cluster, everything about a person lies on one shard.

## Growth

A row with its index entries is about 350 bytes (to be compared with the size on your disk: `SELECT pg_total_relation_size('places') / count(*) FROM places`). 200 million places are 70 GB: one server with replicas is
enough for years. The limit that comes first is the memory of the nodes, see [14](14-capacity-and-performance.md).
