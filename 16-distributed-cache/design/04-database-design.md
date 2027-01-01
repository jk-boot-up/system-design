# 04 Data design

Two kinds of data: rows in PostgreSQL, which are the truth, and entries in memory, which are copies.

## PostgreSQL
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--postgresql.dark.svg">
  <img alt="PostgreSQL diagram" src="diagrams/database-design--postgresql.light.svg">
</picture>

**No foreign key** from the note to the product: the note names a cache key, not a row, and must survive the deletion of the product.

**The index** `cache_invalidations_due (not_before)` serves the only query of the relay: the oldest notes that are due, `FOR UPDATE SKIP LOCKED`, so two instances never work on the same note and never wait for each other. The table is nearly empty all the time: at 100 changes per second and two seconds of waiting, about 200 rows.

**The update** changes a row only when something is different (`IS DISTINCT FROM`). A request that arrives twice raises the version once and writes one note.

## An entry in memory
| Field | Bytes, about | Purpose |
|---|---|---|
| Key and value | their length | |
| `version` | 8 | Which of two writes is newer |
| `expiresAt` | 8 | Time of the node's own clock that only goes forward |
| `hash` | 8 | For the frequency sketch |
| `prev`, `next`, `list` | 12 | Place in the eviction list |
| `timerPrev`, `timerNext`, `timerSlot` | 12 | Place in the timer wheel |
| Object headers, map slot, string and arrays | about 140 | The price of plain Java objects |

`StoreBench` fills a store with 200,000 entries of 117 bytes of key and value and measures 302 bytes per entry on the heap, so 185 bytes are overhead. The store counts 200, a little on the safe side. For values of 400 bytes a third of the memory is overhead; for values of 4 kB it is five percent. **Small values are expensive**: ten attributes of a product under ten keys take four times the memory of one entry with all ten.

## Keys
`product:v1:42` = what : format : id. When the JSON gets another shape, the new version of the service uses `v2` and never meets the old shape. During a rolling update both exist side by side, and the old entries expire by themselves.

## Structures in a segment
| Structure | For | Cost of one operation |
|---|---|---|
| Hash map | Finding a key | One lookup |
| Three linked lists (window, probation, protected) | Eviction order | A few pointers |
| Frequency sketch, 4 rows of 4-bit counters | Who is more popular | Four reads |
| Timer wheel, 1,024 slots of 256 ms | Giving back expired memory without searching | A few pointers |
| Leases | Who may load | One lookup, only on a miss |
| Tombstones, 30 seconds | Stopping old copies after a delete | One lookup per write |

There are 16 segments. The top bits of the hash choose one, so two requests meet at a lock only if their keys fall into the same sixteenth.

## Versions
A version is `max(last version + 1, time of day in microseconds)`. A node that receives a copy raises its own counter to the version of the copy. So when it becomes the owner, everything that it writes is newer than everything it has seen, even if its clock is behind. Versions are compared for one key only; they say nothing about the order between keys.
