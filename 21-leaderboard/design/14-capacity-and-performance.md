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
| Redis | 60,000,000 × 100 bytes (measured) | 6.0 GB |
| `board_best` | 60,000,000 × 216 bytes with both indexes (measured) | 13.0 GB |

The history needs partitions and cheap storage for old months. The boards fit into the memory of a few ordinary servers.

## Bandwidth

A head with ten rows is about 1 KB, a rank 0.3 KB, neighbours 0.7 KB: together 2 KB per look. At peak 17,361 ÷ 3 × 2 KB = 11.6 MB a second, about 93 megabits. Not a concern.

## Nodes

| Part | Arithmetic | Count |
|---|---|---|
| Redis | memory: 6.0 GB at 3 GB each and 75 % full | 3 servers, 16 shards |
| Redis, work | 5,787 ranks × 5 % near the top × 16 shards + 5,787 neighbours × 16 + 2,894 raises × 2 = 103,010 calls a second | about 34,000 scripts a second for each of 3 servers. This was not measured; test it before buying, and add servers if one core does not keep up |
| PostgreSQL | 5,787 short transactions a second | one primary with fast disks, one standby |
| Service | 23,148 requests a second in all ÷ 776 for one node (two nodes reached 1,551 here, sharing 8 cores with everything else) | 30 at full load, 60 with half of it in reserve |

The 5 % is an assumption: how many of those who ask are among the best 10,000. Neighbours are always exact, and that makes them the larger part of the work in Redis. If it grows too large, show the neighbours only on demand.

## Measured here

Full output, machine and commands are in [the results](../tests/performance/results.md). All parts, load generator included, share 8 cores.

| Load | A second | p50 | p95 | p99 | Served | Refused | Failed |
|---|---|---|---|---|---|---|---|
| head of the board | 1,701 | 13.5 ms | 51.9 ms | 113.7 ms | 10,225 | 0 | 0 |
| rank, counted in all shards | 1,176 | 21.4 ms | 64.5 ms | 109.0 ms | 7,074 | 0 | 0 |
| rank, auto (mostly estimated) | 2,250 | 9.9 ms | 38.4 ms | 62.7 ms | 13,530 | 0 | 0 |
| five neighbours each way | 1,031 | 21.9 ms | 82.2 ms | 184.2 ms | 6,210 | 0 | 0 |
| whole game (run and score) | 479 | 57.4 ms | 145.0 ms | 236.5 ms | 3,843 | 0 | 0 |
| mixed, as fast as possible | 1,551 | 11.1 ms | 73.3 ms | 120.9 ms | 12,436 | 0 | 0 |
| mixed, steady at half of that | 775 | 1.5 ms | 11.0 ms | 32.4 ms | 11,625 | 0 | 0 |
| mixed, overloaded | 66 | 14158.3 ms | 16948.8 ms | 17295.0 ms | 1,279 | 3,098 | 18,873 |
| mixed, steady again | 681 | 8.7 ms | 221.5 ms | 484.4 ms | 3,405 | 470 | 0 |

| Other measurements | |
|---|---|
| Filling all shards from PostgreSQL | 1,400,030 entries in 11.0 seconds |
| Memory of both Redis servers | 133 MB |
| Rank by counting in SQL, places 100 / 500,000 / 990,000 | 0.2 / 37.7 / 97.0 ms |
| Skip list, a million players: rank / move | 1.6 µs / 2.5 µs |
| Estimate from the summary | 0.45 µs, mean error 0.36 % |

## What limits it

- **Whole games: the commit.** Each game is two transactions, and each waits for the disk. 479 games a second are about 958 commits.
- **Reads: processor time of the whole computer.** A head comes from memory and still reaches only 1,701 a second, in the same range as ranks that ask every shard. So the stores are not the limit. HTTP, JSON, Docker's port forwarding and the load generator are, all on the same cores.
- **Noise.** Other builds ran beside the test. Differences of a third between two lines mean nothing here; the estimate ("auto") and the count in all shards differ by nearly two.
- **Overload, three times too much: bad, and worth knowing.** Of 23,250 requests 1,279 were served, 3,098 refused at once, and 18,873 failed at the client, mostly by its own limit of 10 seconds. The limit of 32 requests per node protects the database and the memory. It cannot help requests that wait for a connection in front of the service, in Docker's port forwarding and in the generator, which opens thousands of connections from one process. Load has to be shed at the edge as well. Nothing crashed, and in the five seconds after the overload the service again answered 681 of 775 requests a second and refused the rest.

## Ten times more

- **100 million scores a day and more.** 29,000 at peak are too many commits for one primary. Put a log in front, partitioned by player, and write bests in batches of a few hundred. The answer to the player then says "received", and the board follows within a second.
- **600 million entries**: about 60 GB, so ten times the Redis servers. Filling an empty shard from the database no longer takes seconds. Give each shard a replica, and keep the filling for the case that both are lost.
- Exact ranks now ask over a hundred shards. Lower `exact-up-to`, or keep a separate small sorted set with only the best 10,000 of all shards.

## A hundred times more

- One board for everybody loses its meaning; people compare themselves with their region or league. Cut by group first. Each group is again the system described here.
- The estimate keeps working: its size grows with the logarithm of the board. 25 million players in one shard need fewer than 850 kept places.
- The history belongs in object storage and is read by analytics, not by this service.
