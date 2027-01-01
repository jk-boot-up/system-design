# 0007 One right to load
**Accepted.**

## Context
A popular key expires. In the next 30 ms, the time of one query, every request for it misses. At 2,000 requests per second for this key these are 60 equal queries at once; with a slower query it is worse, and the more the database suffers, the slower the query gets. That is a stampede.

A second problem looks different and has the same root. A reader misses and reads the old row. A writer commits the new one and deletes the key. Now the reader stores the old value, and it stays for ten minutes.

## Options
| Option | What it gives | What it costs |
|---|---|---|
| Nothing | — | 60 queries for one value |
| Single-flight in each process | One query per process, without any protocol | With 100 processes still 100 queries; does not help against the old value |
| A lock in the cache (set if absent) | One query for all | A second key per key, its own time to live, and still no help against the old value |
| Leases (chosen) | One query for all, and the old value is refused | The node must know about the right to load |
| Early refresh by chance | The key never goes missing at all | Does nothing for a key that was deleted or never there |

## Decision
Three layers, each for what the others cannot do:

1. **Single-flight** in the process: callers of the same key share one request.
2. **A lease** from the node: on a miss, `GETL` gives one caller a random token and tells the others to wait. The value is stored with the token (`SETL`). A delete ends the lease, so a value that was read before the delete is refused. If the loader dies, the lease ends after two seconds and the next caller gets one.
3. **Early refresh**: near the end of the life each reader throws a die, and the winner reloads in the background. The formula is: refresh when −ln(random) × load time ≥ time left.

Lives are also spread by ±10 %, so that keys that were loaded together do not expire together.

## Consequences
- Measured on the compose stack with 60 requests at the same moment on two services: see the table in document 14. The integration tests check the same with real nodes.
- Those who wait ask again after 5, 10, 20, up to 80 ms plus a random part. They see the value a little later than possible; a push would be faster and would need an open request per waiter.
- Leases are not copied to the second node. After a failover a stored token is refused and the value is loaded once more.
- A limit of 16 concurrent loads per process stands behind all of this: when everything misses, some callers get status 503 instead of the database being lost for all.

## When to choose differently
One process only: single-flight is enough. If showing a value that is a few seconds old is fine, keep it past its end and give it to everybody who waits; that removes the waiting too.
