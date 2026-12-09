# 3. Immutable snapshots and atomic swap

Length: about 6 minutes (about 780 words). Checked against: [ADR 0004](../adr/0004-immutable-snapshots.md), `service/SnapshotService.java`, `store/QueryStore.java` (`dataVersion`, `streamEffective`), `application.yml` (`rebuild-interval: 30s`, `max-snapshot-age: 10m`), `api/TypeaheadController.java` (`/admin/rebuild`), [14 capacity](../14-capacity-and-performance.md).
Acronyms spelled out: API, ETag (E tag), JVM, GC (garbage collection).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Thousands of lookups a second read the trie. New counts want to change it. How do readers and writers avoid each other?

## Scene 2: The mutable trie problem (80 s)
**On screen:** WRONG: every search updates the trie, and recomputes the top lists on the path up to the root. Readers and writers need locks.
**Narration:** The obvious way is to update the trie on every search. But each update changes the lists of every node on the path to the root. Readers would need locks, or a complex lock free structure. And the busiest queries would be the busiest writes.

## Scene 3: Build aside, swap once (110 s)
**On screen:** `current` = one reference. Every 30 s: data version changed or the snapshot is older than 10 min? → read all queries with decayed score ≥ 3.0, drop blocked → `Trie.build` → `current.set(new)`. Readers: `current.get()` once per request.
**Narration:** The trie is never changed. It is built whole. Every thirty seconds each node asks: did the data change, or is my trie older than ten minutes? If so, it reads the table, applies the fading, drops the blocked phrases, and builds a new trie off to the side. [pause] Then one reference is changed to point at the new trie. That one write is atomic. A request reads the reference once, and uses that trie to the end. Nobody waits, and nobody sees a half built trie. The old trie is cleaned up when the last reader is done.

## Scene 4: Same data, same version (90 s)
**On screen:** `dataVersion` from the table and the blocklist → `ETag: W/"<version>"`. Both nodes build from the same table: same version → the same ETag.
**Narration:** Each snapshot carries a version, which comes from the data. Both nodes build from the same table, so after a rebuild they have the same version. That is the E tag the answers carry. A cache or browser can revalidate against either node. [pause] There is no coordination between nodes. They converge by reading the same table.

## Scene 5: Failures (60 s)
**On screen:** build fails → keep the previous trie, log, try again. First build fails → empty trie until the next attempt. `POST /api/v1/admin/rebuild` → flush this node's counts and rebuild now.
**Narration:** If a rebuild fails, the node keeps serving the old trie, and tries again. If the very first build fails, it serves empty answers until the next try. An admin can force a flush and a rebuild with one call, which also returns the version and the number of queries.

## Scene 6: The cost (60 s)
**On screen:** delay: up to the rebuild interval; memory: two tries at once during a rebuild; at 100 M queries build in a separate job, ship a serialised snapshot.
**Narration:** There are two costs. A new count appears only after the next rebuild, up to thirty seconds. And during a rebuild, a node holds two tries. At a hundred million queries, streaming the table takes minutes. Then the trie should be built in a separate job, and nodes would load a ready snapshot. That is the first change when the table outgrows ten to twenty million queries.

## Scene 7: Closing (15 s)
**Narration:** Never edit what many are reading. Build a new one, and swap. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
