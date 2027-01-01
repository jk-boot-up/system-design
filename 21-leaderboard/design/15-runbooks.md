# 15 Runbooks

Commands are for the local stack. In Kubernetes use `kubectl exec` on `redis-0`, `redis-1` and the database. `C="docker compose -f deploy/compose/compose.yaml"`.

## The boards come from the database (BoardFromDatabase)

*Seen as:* `source: "database"`, `leaderboard_cold_shards` above 0.

1. Which server? `for r in redis-a redis-b; do $C exec $r redis-cli PING; done`
2. No answer: start it, or let Kubernetes replace the pod. Nothing has to be restored.
3. It answers: is the filling running? `$C logs leaderboard-1 leaderboard-2 | grep -i fill`
4. "filling stopped" again and again: look at the memory, `redis-cli INFO memory`. If `maxmemory` is reached, writes are refused. Raise it, then the next attempt succeeds.
5. Done when `source` says `shards`. Scores were safe the whole time.

## The outbox grows (OutboxGrows)

1. `SELECT shard, kind, count(*), min(created_at) FROM projection_outbox GROUP BY 1, 2;`
2. All rows in the shards of one server: that server cannot be reached. See above.
3. All shards: is the relay running? Look for errors of `Projector` in the logs. An `IllegalStateException` with "OOM" means Redis is full.
4. Do not delete rows by hand while a shard is warm. They are the only note of what is missing. If you must, delete the warm markers afterwards (next runbook).

## I do not trust a shard

After a failover to a replica, after restoring PostgreSQL, or when a player says that their score is missing.

1. Compare: `SELECT sort_key FROM board_best WHERE board_id = 'season-12' AND player_id = 'mira'` and `redis-cli ZSCORE lb:{s0}:season-12 mira`.
2. PostgreSQL is higher or has rows that Redis lacks: `redis-cli DEL lb:{s0}:warm`. The shard is filled over the existing data, which only raises.
3. Redis has something that PostgreSQL does not (after restoring an older backup): raising does not help. Empty the server with `redis-cli FLUSHALL`; it is filled from the start.

## Add a Redis node

`shard modulo servers` decides where a shard lives, so a change moves shards.

1. Choose a quiet hour. Check that PostgreSQL has room: it will carry the reads.
2. Empty the new server. A server that was used before may hold an old board with a warm marker, and it would be believed.
3. Roll out the new `REDIS_NODES` to all service nodes. While both versions run, each delivers to its own idea of the right server.
4. When the last old node is gone, run `redis-cli FLUSHALL` on **every** server. Everything is filled once, from the truth.
5. Watch `leaderboard_cold_shards` return to 0.

The same steps apply to `LEADERBOARD_SHARDS`. For boards that take minutes to fill, write to the old and the new layout for a while instead; this is not built here.

## A cheat is at the top

1. `POST /api/v1/admin/players/{player}/ban` with a moderator's token. The score leaves all open boards at once.
2. A closed board already gave out a medal? Final standings are not changed by a ban. Decide with the game team; a correction is a manual SQL change of `final_standing` with a note.
3. Many at once: raise a lower limit in `points-per-second` and look at `GET /admin/reviews`.

## A new bonus sends honest scores to review (ManyDoubtful)

1. Raise `leaderboard.start-bonus` or `points-per-second` and roll out.
2. Approve what was set aside: list with `GET /admin/reviews`, approve each. They count from the time they were reached.

## A board was not closed (BoardNotClosed)

1. `SELECT id, ends_at FROM board WHERE closed_at IS NULL AND ends_at < now();`
2. Look for errors of `BoardCloser`. A unique-key error in `final_standing` means somebody inserted rows by hand; remove them. The next run, within ten seconds, does the rest.

## PostgreSQL is down

Scores are refused with 503 and `Retry-After`; clients keep the run and send it again. Tickets are valid for 30 minutes. Open boards are still answered from Redis, but readiness fails, so the load balancer stops sending traffic after a few seconds. In a long outage take `db` out of the readiness group to keep the boards visible.
