# 0006 Redis without a disk, filled from PostgreSQL

## Context

Redis holds a copy ([0003](0003-ledger-and-outbox.md)). When a server restarts, the copy has to come back. The dangerous moment is right after the restart: an empty sorted set looks exactly like a board without players, and a player with a million points would be told that they are first of nobody.

## Options

| Option | Good | Costs |
|---|---|---|
| Append-only file or snapshots | back in seconds without the database | the file may be a second old, so the boards still have to be compared with PostgreSQL afterwards; a volume per server; memory peaks while the file is rewritten |
| A replica per server | no gap at all in most failures | twice the memory; the last writes may be missing after a failover; both copies can still be lost together |
| **No disk; a warm marker; filling from PostgreSQL** | one way to recover, used after every kind of loss, and therefore well tested | reads fall back to PostgreSQL while the filling runs |

## Decision

Redis runs with `--save "" --appendonly no`. Every shard has a key `warm`. All reads check it inside the same script that reads the board, and a missing marker means "I do not know", never "nobody". The service then answers from PostgreSQL and fills the shard.

The marker is set by a script that first compares a token written when the filling began. If Redis restarted half way, the token is gone and the filling starts again. Without that check, half a board would be declared complete.

New scores keep arriving during the filling. Both only raise, so the order does not matter. Banned names are loaded before the scores, so no banned player slips in.

## Consequences

- One mechanism covers first start, crash, failover, a new shard and "I do not trust this copy": delete the marker.
- While it runs, PostgreSQL carries the reads. The head of a board is as fast as ever. Exact ranks are limited to four at a time per node and 500 ms, so they cannot push out the scores.
- The time to fill grows with the number of players. The measured value is in [14](../14-capacity-and-performance.md).

## When to choose differently

When the filling takes longer than people accept slow ranks. With 100 million players per board that is the case: add a replica per shard for everyday failures, and keep the filling for the rare ones.
