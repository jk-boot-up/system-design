# 0004 Shards by player, not by score

## Context

One Redis server does its work on one thread. A very big board, or many boards, has to be spread over several. The board is one ordered list, and there are two natural ways to cut it.

## Options

| Option | Head | Rank of a player | One new score | Costs |
|---|---|---|---|---|
| One sorted set | one read | one read | one write | one thread and one memory are the limit |
| Cut by score: 0–25,000, 25,000–50,000, … | one read from the top shard | position in one shard, plus the sizes of the shards above | often two shards: out of the old, into the new | the cuts must follow the players; moving between shards is not atomic |
| **Cut by player: hash of the id** | the best K of every shard, merged | one count in every shard, added up | one shard, all boards at once | every rank asks all shards |

`./gradlew bench` measures both ways with a million results of 200,000 players. Most rounds end early, so low scores are common, as in real games. The score ranges are four equal parts of the scale.

| | Writes per shard | Players per shard | Improvements that move a player to another shard |
|---|---|---|---|
| By player | 25.0 / 25.0 / 25.0 / 25.0 % | 25.0 / 25.0 / 25.0 / 25.0 % | none |
| By score | 48.3 / 21.0 / 16.6 / 14.1 % | 14.9 / 20.0 / 27.9 / 37.2 % | 33.5 % |

## Decision

By player: CRC32C of the id modulo the number of shards. The shard of a player is the same on all boards, so one submission is one script on one server, although it changes three boards.

The merge needs only the best K of each shard. Somebody among the best K overall has fewer than K players ahead anywhere, so also in their own shard.

Ranks add up exactly. Everybody ahead of me lives in one shard only, so nobody is counted twice. This needs the same tie rule everywhere, down to the order of bytes.

There are more shards than servers (4 on 2 here, 16 on 2 in the Kubernetes files). A server is added by moving whole shards.

## Consequences

- Writes scale with the number of servers. Exact ranks do not: each asks every shard. With 4 shards that is nothing. With 100 shards, the slowest of a hundred answers decides, and 1,000 ranks a second become 100,000 calls. This is the reason for the [estimate](0005-estimated-ranks-for-the-tail.md).
- The shards are asked at the same time but not at the same instant. If somebody overtakes me between two answers, my rank can be wrong by one until the next request.
- One missing shard makes the whole board unknown. We never show a board with holes; PostgreSQL answers instead.

## When to choose differently

- **Up to some ten million players, one Redis is enough**; use a single shard and all of this falls away. Set `LEADERBOARD_SHARDS=1`.
- By score, if nearly all reads are heads or deep pages and scores rarely change, for example the results of a yearly exam. Choose the cuts from the distribution and not from the scale.
- By region or league, if players only ever see their own group. Then each group is a small board of its own, which is the best cut of all.
