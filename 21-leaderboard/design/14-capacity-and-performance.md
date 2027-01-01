# 14 Capacity and performance

## From users to load

| Step | Arithmetic | Result |
|---|---|---|
| Scores a day | 10,000,000 players × 5 rounds | 50,000,000 |
| Scores a second, average | 50,000,000 ÷ 86,400 | 579 |
| Scores a second, evening peak | 579 × 5 | 2,894 |
| Transactions at peak | 2 per round (start, score) | 5,787 a second |
| Reads a day | 10,000,000 × 10 looks × 3 calls | 300,000,000 |
| Reads a second | 300,000,000 ÷ 86,400 | 3,472 |
| Reads at peak | 3,472 × 5 | 17,361 a second |
| of these ranks, a third | 17,361 ÷ 3 | 5,787 a second |

## Storage

| What | Arithmetic | Result |
|---|---|---|
| One row of `submission` | 24 header + 16 run id + 12 player + 8 score + 16 two times + 8 status + padding ≈ 90 bytes, and about 40 bytes in the primary key | 130 bytes |
| Scores a year | 50,000,000 × 130 bytes × 365 | 2.4 TB |
| Entries on open boards | 30 million season + 20 million week + 10 million day | 60 million |
| Redis | 60,000,000 × @@BYTES@@ bytes (measured) | @@REDISGB@@ GB |
| `board_best` | 60,000,000 × @@PGBYTES@@ bytes with both indexes (measured) | @@PGGB@@ GB |

The history needs partitions and cheap storage for old months. The boards fit into the memory of a few ordinary servers.

## Bandwidth

A head with ten rows is about 1 KB, a rank 0.3 KB, neighbours 0.7 KB: together 2 KB per look. At peak 17,361 ÷ 3 × 2 KB = 11.6 MB a second, about 93 megabits. Not a concern.

## Nodes

| Part | Arithmetic | Count |
|---|---|---|
| Redis | memory: @@REDISGB@@ GB at 3 GB each and 75 % full | @@REDISN@@ servers, 16 shards |
| Redis, work | 5,787 ranks × 5 % near the top × 16 shards + 5,787 neighbours × 16 + 2,894 raises × 2 = @@REDISCALLS@@ calls a second | one core does several times that |
| PostgreSQL | 5,787 short transactions a second | one primary with fast disks, one standby |
| Service | @@NODEARITH@@ | @@NODEN@@, three at least for safety |

The 5 % is an assumption: how many of those who ask are among the best 10,000. Neighbours are always exact, and that makes them the larger part of the work in Redis. If it grows too large, show the neighbours only on demand.

## Measured here

Full output, machine and commands are in [the results](../tests/performance/results.md). All parts, load generator included, share 8 cores.

@@TABLE@@

| Other measurements | |
|---|---|
| Filling all shards from PostgreSQL | @@ENTRIES@@ entries in @@REBUILD@@ |
| Memory of both Redis servers | @@REDISMB@@ |
| Rank by counting in SQL, places 100 / 500,000 / 990,000 | @@SQL100@@ / @@SQL500@@ / @@SQL990@@ ms |
| Skip list, a million players: rank / move | 1.6 µs / 2.5 µs |
| Estimate from the summary | 0.45 µs, mean error 0.36 % |

## What limits it

@@LIMITS@@

## Ten times more

- **100 million scores a day and more.** 29,000 at peak are too many commits for one primary. Put a log in front, partitioned by player, and write bests in batches of a few hundred. The answer to the player then says "received", and the board follows within a second.
- **600 million entries**: about @@REDIS10@@ GB, so ten times the Redis servers. Filling an empty shard from the database no longer takes seconds. Give each shard a replica, and keep the filling for the case that both are lost.
- Exact ranks now ask over a hundred shards. Lower `exact-up-to`, or keep a separate small sorted set with only the best 10,000 of all shards.

## A hundred times more

- One board for everybody loses its meaning; people compare themselves with their region or league. Cut by group first. Each group is again the system described here.
- The estimate keeps working: its size grows with the logarithm of the board. 25 million players in one shard need fewer than 850 kept places.
- The history belongs in object storage and is read by analytics, not by this service.
