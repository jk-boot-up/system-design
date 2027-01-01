# Runbooks

Commands are for the local stack. `C="docker compose -f deploy/compose/compose.yaml"`.

## Searches fail or are slow

1. Is it one node or all? `curl -s localhost:21200/actuator/health/readiness` and the same on 21201.
2. How many places are checked for each search? Divide `places_search_checked_sum` by `places_search_checked_count`.
   - As always, but slower: the computer is busy. Look at CPU, then add nodes.
   - Much more than before: somebody asks with `count=true` or with large circles in dense cities. Find the client at the gateway and limit it.
3. `places_details_cache_failures_total` rising? Redis is slow or away. Searches go on with names from the database. Watch its load: without the cache it gets about 20 ids for each search.
4. Answers with `partial: true` mean that Redis *and* the database are in trouble, or the database is away and the cache is not complete.

## The index is old

`curl -s localhost:21200/api/v1/index` shows `ageMillis`.

1. Age growing: the node cannot read. Look at its log for "the index feed could not read changes" and at the database: `$C exec postgres pg_isready`.
2. Age small, but a new place does not appear: a long write transaction holds the horizon back. Find it:
   ```sql
   SELECT pid, backend_xid, now() - xact_start AS age, state, left(query, 60)
   FROM pg_stat_activity WHERE backend_xid IS NOT NULL ORDER BY xact_start;
   ```
   Ask its owner first. If it may be stopped: `SELECT pg_terminate_backend(pid)`. Changes appear within a second afterwards. An import must commit every few thousand rows.
3. With a replica: `SELECT now() - pg_last_xact_replay_timestamp()` there. If it is far behind, let `DB_READ_URL` point to another one and restart the nodes one by one.

## Two nodes give different answers

1. Compare `/api/v1/index` on both. A difference of a few places for a second is normal.
2. If it stays, restart the node with the wrong number. It loads everything again and is ready after that. This is always safe.
3. Keep the log of the node and the time. A lasting difference is a bug in the feed, not something to live with: compare `SELECT count(*) FROM places WHERE NOT deleted` with both sizes.

## Friends do not move

1. `friends_updates_total{result="failed"}` rising: Redis does not take positions. `$C exec redis redis-cli ping`. Phones show "interrupted" and need nothing from us. After it is back, check that `published` rises again.
2. Nothing fails, but one person is not seen. In this order: is their sharing OFF? Do both links exist in `friend_links`? Is there a position: `redis-cli HGETALL 'loc:{user}'`? Does a node listen:
   `redis-cli PUBSUB NUMSUB loc:user`? If a position exists and nobody listens, the next reconciliation repairs it within 15 seconds; if it does not, restart the node of the viewer.
3. All positions are minutes old: compare the clocks of the nodes. A node whose clock is ahead writes times that later positions of other nodes cannot beat.

## Phones are refused with 503

The node has as many connections as it may hold (`FRIENDS_MAX_CONNECTIONS`, 1,000 in the local stack). Look at the other nodes first: if only one is full, the load balancer spreads badly, often after a restart. If all are full, add nodes.
Raise the limit only together with the memory of the container.

## Somebody says: "I switched it off and they still see me"

Treat this as a security incident.

1. `redis-cli HGETALL 'loc:{user}'` must show an `epoch` only, no `body`. If there is a `body`, delete the key at once.
2. `SELECT mode, epoch FROM sharing WHERE user_id = '…'`: OFF, and an epoch not smaller than the one in Redis?
3. The call may have ended with 503 `hide-incomplete`: then Redis was away and the position lived for up to 120 seconds. The app must have shown this. If it did not, that is the bug.
4. What the other phone had already received stays on its screen until its app removes it. Explain that honestly.

## Redis lost all its data

- Details: the hit rate starts at zero, the database gets every id for some minutes. If it is too much, let only a part of the traffic in at the gateway.
- Positions: everybody disappears and comes back with their next position, at most 30 seconds later. The epochs are lost too: for a few seconds, a node with an old setting could publish. The nodes read all settings again when
  they are restarted; do that if sharing was changed in the last minute before the loss.

## Restore of the places database

The transaction numbers of a new cluster start from the beginning, and the nodes remember a high one: they would see no changes at all. After every restore, restart all places nodes. They load everything and take a
new horizon.

## Going back to the version before

`kubectl rollout undo deployment/places-service`. Nothing to clean up: the index is in memory, cache keys carry the version of the row and not of the program. If the JSON of the details has changed, let the release write under a
new key prefix.
