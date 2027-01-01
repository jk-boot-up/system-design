# 0008 Memory only
**Accepted.**

## Context
A node that restarts has lost everything. Should it write to a disk, so that it comes back full?

## Options
| Option | What it gives | What it costs |
|---|---|---|
| Nothing on disk, filled by the others (chosen) | A restarted node cannot bring back anything old; no disk to size, to encrypt or to wait for | Network traffic after each restart; a restart of the whole cluster is a cold start |
| A snapshot every few minutes | A warm start also after a power failure | What was deleted since the snapshot is back: wrong answers |
| A log of all writes | Correct after a restart | A disk write per cache write; replay takes longer than filling from the copy |
| Values on flash, index in memory | Ten times the data per machine | A different design: reads of 100 µs, wear, its own garbage collection |

## Decision
Memory only. The process gets a new incarnation number at each start. The voters see it, put the new incarnation on the map, and for every other node this is a change of the map like any other: whoever holds the copy sends it.

## Consequences
- Filling a node of 6 GB at 100 MB/s takes one minute. During this minute its misses go to the database, and the rolling update therefore waits 60 seconds between two nodes.
- A node that leaves in order (SIGTERM) hands its entries over before it stops, so an update costs no misses.
- If the whole cluster loses power, all is gone. The limit of concurrent loads protects the database while the cache fills. At 5,000 loads per second one million keys take 200 seconds, and since popular keys come first, most of the hit ratio is back much earlier.
- A node that was cut off forgets everything when it comes back, because deletes went to others meanwhile. A node that only just joined does not (`CutOff`): the entries it holds were sent to it for the new map, sometimes before that map reached it, and a first version threw them away.

## When to choose differently
When a cold start would take the database down even with the limit, for example when each value costs a second of computing: snapshots, together with a check of the version on load.
