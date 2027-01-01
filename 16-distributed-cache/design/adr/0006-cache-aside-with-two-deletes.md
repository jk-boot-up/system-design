# 0006 Delete after commit, and once more
**Accepted.**

## Context
A product changes in the database. How does the cache follow? The database and the cache cannot commit together, so there is always a moment between the two, and a process can die in it.

## Options
| Option | What it gives | What it costs |
|---|---|---|
| Only a time to live | Nothing to build | Old prices for up to ten minutes |
| Write the new value into the cache (write-through) | The next read is a hit | Two writers can arrive in the other order and leave the older value for ten minutes; values are cached that nobody reads |
| Write to the cache, and later to the database (write-behind) | Fast writes | A lost node loses orders and prices. Not for a source of truth |
| Delete after the commit (cache-aside) | Order does not matter: a delete twice is still a delete | The process can die before the delete; a slow reader can store the old value after it |
| Delete after the commit, plus a note in the same transaction (chosen) | The delete is certain to happen | One more row per write, a relay, one more miss |
| Read the database's change log | No code in the application; catches changes made by hand | One more system (a log reader), and a delay of its own |

## Decision
Cache-aside. In one transaction the service changes the product and writes the key into `cache_invalidations`. After the commit it deletes the key at once, so the next reader sees the change. Two seconds later a relay deletes the same key again and removes the row; if the cache does not confirm, the row stays and is tried again after 1, 2, 4, up to 30 seconds.

The slow reader is stopped by the lease of record 0007.

## Consequences
- Four failures end well with the same row: the process dies after the commit; the owner is down; the copy did not confirm; the key changed its owner in that very moment.
- The price is at most one extra miss per write. At 1,000 writes per second these are at most 1,000 queries per second, so a system with that many writes should count them.
- If the relay stops, old values live no longer than the time to live. The number of waiting rows is a metric with an alert.
- Another process can still show the old value from its near cache for one second.

## When to choose differently
Values that are expensive to compute and read right after each write: write them through, with a version from the database to settle the order. Many programs write to the same tables: read the change log.
