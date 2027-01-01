# 0007 Redis for speed, the database for the truth

## Context
A bid commits on one node, and the viewers sit on all nodes. The news has to travel between nodes in milliseconds. Losing one piece of news is acceptable, a viewer who stays behind for ever is not.

## Options

| Option | What it costs |
|---|---|
| `LISTEN/NOTIFY` in PostgreSQL | No new component. But a commit with a notification takes a lock for the whole database, so commits of different auctions wait for each other: just what 0001 avoids |
| Kafka | Keeps everything, which nobody needs here. Each node must read all auctions, also those that none of its viewers watch |
| Nodes call each other | Every node must know all others, and a slow one holds up the sender |
| **Redis publish/subscribe, one channel per auction** | One small component (64 MB here). Messages can be lost |
| Only read the database again and again | With 2 s between reads it is simple and always right, but too slow for the last minute |

## Decision
Both of the last two. After the commit the state is published in Redis without waiting. A node subscribes to an auction while it has viewers for it. In addition, each node reads all watched
auctions every two seconds with one query. The hub takes whatever is newest, by the number of the auction, from whichever way.

## Consequences
- When Redis is down, bids are not affected at all, and viewers on other nodes are at most about two seconds behind. The smoke test stops Redis and checks both.
- Redis holds no data, so it needs no disk, no backup and no failover plan.
- The re-read costs one query per node and two seconds, whatever the number of viewers.

## When to choose differently
With a single node neither is needed. If every change must reach the receiver (a bot that has to see each price), use a log with positions, not publish/subscribe.
