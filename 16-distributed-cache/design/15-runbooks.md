# 15 Runbooks

Begin with two questions: does the application answer, and does the database live? If both are yes, there is time.

```bash
curl -s http://NODE:7100/cluster            # its map, whether it serves, entries, hot keys
curl -s http://CATALOG:8080/api/v1/stats    # where answers come from
```

## A node does not serve
**Alert:** `CacheNodeNotServing`. The process lives, but it is fenced or not on the map.
1. `/cluster` on all nodes. Do the others have a map without it? Then it was cut off and will join when it is heard again; look at the network between it and the voters.
2. Is *no* node serving? Then the majority of voters is gone. How many of `CLUSTER_VOTERS` are running? Start those first. The application uses the database meanwhile: go to "The database is flooded by misses".
3. Did it start less than a second ago? A voter abstains for 800 ms after its start.
4. Does its log repeat `map-changed`? Its link is bad in one direction. Take the machine out.

**Do not** restart the other voters to "clean up". Each restart takes away a vote.

## A node died and did not come back
**Alert:** `CacheClusterTooSmall`. Nothing is broken now: the copies answer and new copies have been made. But the memory is smaller, and a second death among three voters ends the cache.
1. Why did it die? `OOMKilled` means the limit is too small for `CAPACITY_MB`; the heap must be at least twice that.
2. Start it again under the same name. Watch `cache_entries` grow; that is the refill.
3. If the machine is lost, start a node with the same name elsewhere. The name counts, not the address.

## Nodes disagree about the map
**Alert:** `CacheMapsDiffer`. For a second after each change that is normal. For a minute it means that a node hears nobody, and then it does not serve either (check `serving`).
1. The node with the lowest epoch is the one that is cut off. Look at its network.
2. If it does serve with an old map, stop it. This must not happen; keep its log and the logs of the voters for the developers.

## The hit ratio falls
**Alert:** `CacheHitRatioLow`.
1. Since when? At a deployment: did the format in the key change (`v1` to `v2`)? Then it recovers within one time to live.
2. A node was replaced: recovers within minutes.
3. Evictions high: the data has outgrown the memory. Add a node (below).
4. Many different keys, each asked once: a crawler or an attack. Find the client at the edge and limit it. W-TinyLFU keeps the popular keys meanwhile.
5. Tastes changed quickly, and nothing else fits: try `EVICTION=LRU` on one node and compare its ratio with the others for an hour.

## Readers see old values
**Alerts:** `CacheDeletesUnconfirmed`, `InvalidationsPile`; or a complaint about a price.
1. Is the row in the database new? If not, the cache is innocent.
2. `SELECT count(*), min(not_before), max(attempts) FROM cache_invalidations;` Many old rows: the relay does not run, or the cluster does not confirm.
3. Was the row changed by hand? Then nobody told the cache. Write the note yourself:
   `INSERT INTO cache_invalidations (cache_key, not_before) VALUES ('product:v1:42', now());`
4. Everything at once is wrong, for example after a wrong import: go through the keys with notes like this in batches. Do not restart all nodes at once; that is a cold start.

## The database is flooded by misses
**Alert:** `DatabaseLoadsRejected`. The limit does its work: some readers get 503 so that the database lives.
1. Is the cache serving? If not, repair that first.
2. If the database has room (CPU under 60 %), raise `MAX_LOADS` step by step: 16 → 24 → 32 per process. Too much makes every query slower and the filling longer.
3. One hot key that is loaded again and again? Then storing fails: look at `refusedStores` in `/api/v1/stats`. A writer that changes the same product many times per second ends each lease.
4. Do not lift the limit "to get through it faster". Without it the queries queue up in the database, where nobody can refuse them.

## Adding and removing a node
- **Add:** raise the replicas of the StatefulSet by one, wait until `cache_entries_moved_total` stands still on all nodes, then the next one. Expect 1/n of the keys to move.
- **Remove:** lower the replicas by one. The node hands over by itself (up to 15 seconds here; raise the grace period for large nodes). Never remove a voter this way.
- Best time: not at the evening peak, because the moves use the same network.

## Restarting everything
Avoid it. If it must be: one node at a time, 60 seconds apart. If all are down already, start the voters together, let traffic in slowly at the edge (10 %, 25 %, 50 %, 100 %), and watch the hit ratio before each step.
