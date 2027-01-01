# 04 Database design

## PostgreSQL

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--postgresql.dark.svg">
  <img alt="PostgreSQL diagram" src="diagrams/database-design--postgresql.light.svg">
</picture>

### The sort key

`sort_key = score × 2^22 + (2^22 − 1 − seconds since the board opened)`

An example. Otto reaches 840 points at 10:15:05, which is second 36,905 of the day. Mira reaches 840 at 10:15:10.

```
otto  840 × 4,194,304 + 4,194,303 − 36,905 = 3,527,372,758
mira  840 × 4,194,304 + 4,194,303 − 36,910 = 3,527,372,753
```

Otto's number is larger by five, so Otto is ahead. Reading it back: divide by 2^22 for the score; the rest gives the time.

### Indexes and what each is for

| Index | Serves |
|---|---|
| `board_best (board_id, player_id)` primary key | "what is my best", and the raise |
| `board_best (board_id, sort_key DESC, player_id DESC)` | the head, neighbours and counting without Redis; the final standings |
| `board (ends_at) WHERE closed_at IS NULL` | what has to be closed; holds three rows |
| `submission (accepted_at) WHERE status = 'QUARANTINED'` | the moderators' list |
| `player (id) WHERE banned_at IS NOT NULL` | the banned players for a filling |

The order index makes each improvement dearer: the key is part of an index, so PostgreSQL has to write a new row version and touch both indexes. It pays for the days without Redis.

### Details that are easy to get wrong

- **Collation.** `player_id` is `COLLATE "C"`: compared byte by byte, as Redis does. With a language-aware collation `_` and capital letters sort differently, and players with equal keys would swap places between the two stores.
- **The upsert has a condition.** `ON CONFLICT … DO UPDATE … WHERE excluded.sort_key > board_best.sort_key`. Without it every weaker score would write a new row version for nothing.
- **Boards are created ten seconds ahead.** A transaction that starts before midnight may read the clock after it.

### Growth and cleaning up

`submission` is the only table that grows for ever. In production it is partitioned by month, and old months go to cheap storage. `board_best` of a closed board can be dropped once its final standings are written; partitions by board make that instant. Neither is built here: the tables are plain, and nothing deletes old rows.

## Redis

| Key | Type | Content |
|---|---|---|
| `lb:{s2}:daily-2026-12-31` | sorted set | member = player id, score = sort key |
| `lb:{s2}:banned` | set | banned players of this shard |
| `lb:{s2}:warm` | string | present: the shard has been filled since this Redis started |
| `lb:{s2}:loading` | string | token of the filling that is going on |

The part in braces is the hash tag. In a Redis Cluster everything with the same tag lives on the same node, and only then may one script touch several keys. Sorted sets expire one hour after their board ends.

Shard of a player: CRC32C of the id, modulo the number of shards. Redis server: shard modulo the number of servers.

## In memory

| What | Size | Age |
|---|---|---|
| Head of each open board | 100 rows | up to 500 ms, up to 5 s if a refresh is slow |
| Summary of each open board | about 510 keys per shard at 250,000 players | about 5 s |
