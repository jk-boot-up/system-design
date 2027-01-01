# 01 High-level design

## The idea in five sentences

PostgreSQL remembers every score. Redis keeps the open boards sorted, cut into shards by player, and may lose them at any time. A score is written to PostgreSQL together with a note, and the note is delivered to Redis until Redis has confirmed it. Score and time are packed into one number, so the best result is simply the largest number, and delivering it twice or late changes nothing. Ranks near the top are counted in all shards; ranks in the tail are estimated from a small summary in memory.

## The parts

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/high-level-design--the-parts.dark.svg">
  <img alt="The parts diagram" src="diagrams/high-level-design--the-parts.light.svg">
</picture>

| Part | Job | Why it is separate |
|---|---|---|
| PostgreSQL | the truth: scores, bests, bans, final places | transactions, history, survives a crash |
| Redis | the order of the open boards | position of a player in about log n steps |
| Write side | check, record, then deliver | a request ends as soon as the score is safe |
| Relay (`Projector`) | deliver what the request could not | the process may die right after the commit |
| `Rebuilder` | fill shards that lost their data | Redis has no disk here |
| `BoardCloser` | final places and medals | must happen once, from the truth |
| Read side | shards first, database when needed | a missing shard must not become a wrong board |

There is one service and not five. Every part works on the same few tables, and a split would turn one transaction into a conversation between services.

## The hard parts

**Counting.** In a table, the rank is the number of rows ahead. An index finds the start at once and must still walk over every row ahead. A sorted set stores in each link how many places it jumps, and adds up a handful of jumps instead. [ADR 0001](adr/0001-sorted-sets-not-sql-ranks.md) has the measurements and [ADR 0009](adr/0009-skip-list-by-hand.md) the list.

**Ties.** Redis orders by one number. We put the score in the upper 31 bits and the time left in the lower 22. See [ADR 0002](adr/0002-score-and-time-in-one-number.md).

**Two stores.** They will differ for moments. What matters is that the difference always closes by itself, in one direction. The outbox does that, and it stays simple because the maximum is indifferent to order and repetition. See [ADR 0003](adr/0003-ledger-and-outbox.md).

**Many shards.** A player lives in one shard, on all boards. Heads are merged, ranks are added. See [ADR 0004](adr/0004-shard-by-player.md).

**The tail.** Asking every shard for every one of a hundred million players does not scale. The estimate does, with a proven margin. See [ADR 0005](adr/0005-estimated-ranks-for-the-tail.md).

**Cheats.** The client cannot be trusted, so the server measures how long a run took. See [ADR 0008](adr/0008-server-side-trust.md).

## What happens when something fails

| Failure | Scores | Boards | Recovery |
|---|---|---|---|
| A service node dies | retried on another node, counted once | from the other nodes | its outbox rows are taken over within 200 ms |
| A Redis server is gone | taken as usual | head and neighbours from PostgreSQL; tail ranks estimated; exact ranks limited | filled when it is back |
| Redis comes back empty | as usual | the same until the shard is warm | about a second to start, then the filling |
| PostgreSQL is gone | refused with 503, safe to repeat | open boards from Redis while nodes stay reachable | a standby takes over; clients send again |
| More requests than the node can work on | the 33rd at once gets 503 immediately | the same | the client sends again; more nodes are started |
| Two nodes do the same job | – | – | row locks and an advisory lock let one through |

## Choice of technology

- **Java 25 with Spring Boot 4.2 and virtual threads.** Nearly all time is spent waiting for two stores; a virtual thread per request keeps the code in straight lines.
- **PostgreSQL 18.** One row per player and board, an upsert with a condition, `SKIP LOCKED` for the relay.
- **Redis 8.4** with Lua scripts, because "is this shard filled?" and "what is on it?" must be one question.
- **Lettuce without Spring Data**, because every read is one script per shard, all sent at the same time over one connection per server.
- No broker, no scheduler, no coordination service. The tables already do these jobs, and each would be one more thing that has to run in 8 GB.
