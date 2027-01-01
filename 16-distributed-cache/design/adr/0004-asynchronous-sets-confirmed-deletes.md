# 0004 Wait for deletes, not for sets
**Accepted.**

## Context
Each key has a copy on a second node, so that the death of a node does not send its share of the reads to the database. With 24 nodes that share is about 4 % of the traffic, which at a 5 % miss ratio nearly doubles the database's load. The question is what the owner waits for before it answers a write.

A cache has two kinds of writes, and losing them is not equally bad:
- A lost **set** means that after a failover the key is missing. The next reader loads it. Cost: one query.
- A lost **delete** means that after a failover the old value is back. Every reader gets a wrong price until the time to live ends, ten minutes later.

## Options
| Option | What it gives | What it costs |
|---|---|---|
| No copy | All memory for different keys | A dead node is a wave of misses: 1/n of all keys at once |
| Copy, wait for nothing | Fastest | A failover can bring deleted values back |
| Copy, wait for both kinds | Simple to explain | Every fill of the cache waits for a second node, for no real gain |
| Wait for deletes only (chosen) | Deletes are safe, fills are fast | Two code paths; a delete fails when the copy is silent |
| Quorum of three | Survives a failure in the middle of a write | Three times the memory, for data that the database has anyway |

## Decision
Sets are sent to the copy and not waited for. A delete is answered only after the copy has confirmed, within 100 ms; otherwise the answer is `NOREPL`, and the caller must delete again (record 0006 makes sure that somebody does).

Every write carries a version. The copy ignores what is older than what it has, and a delete leaves a marker with its version for 30 seconds, so a set that comes late cannot bring the key back.

## Consequences
- The copy costs half of the memory: 24 nodes hold as many different keys as 12 without copies would.
- If the link to a copy fails, sets may be missing there, and worse, an older value of the same key may still be there. The owner notes that this copy is behind and sends all of its entries again.
- In a failover the last few milliseconds of sets are gone. The smoke test counts them; they cost one query each.

## When to choose differently
When the database can carry the misses of a lost node, drop the copy and use all of the memory. When the cache holds data that exists nowhere else, such as sessions, wait for sets too, and think about a store with a log instead.
