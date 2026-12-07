# 5. What is not durable yet: in-memory first

Length: about 5 minutes (about 650 words). Checked against: [ADR 0005](../adr/0005-in-memory-first.md), [15 runbooks](../15-runbooks.md), [STATUS](../../STATUS.md), `core/LocalStore.java`.
Acronyms spelled out: RAM, WAL (write-ahead log), fsync, StatefulSet.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Every design has a weak spot. A good design names it. Ours is durability, and this video is about exactly that.

## Scene 2: What survives, what does not (110 s)
**On screen:** table. ONE NODE LOST: survives (two other copies). ROLLING RESTART, one node at a time: survives (hints and read repair refill). ALL THREE COPIES OF A KEY RESTART TOGETHER: lost. CAPACITY: bounded by RAM.
**Narration:** The nodes keep data in memory. With three copies across zones, losing any one node loses nothing. A rolling restart, one node at a time, is also safe. The returning node is refilled by hints and by reads. [pause] But if all three copies of a key restart at once, the key is gone. And the store can hold only as much as memory allows.

## Scene 3: So what should you do (60 s)
**On screen:** rule: "do not make this cluster the only copy of data that matters".
**Narration:** The rule is simple. Until the next step exists, do not make this cluster the only copy of anything that matters. Pastes are a fair use. A bank balance is not.

## Scene 4: The next step (90 s)
**On screen:** per node: write-ahead log → snapshot; configurable fsync policy; then anti-entropy with Merkle trees.
**Narration:** The plan has two parts. First, each node writes every change to a write ahead log on disk, and takes a snapshot now and then. How often the log is forced to disk is a setting, a trade between speed and safety. [pause] Second, anti entropy. Nodes compare compact summaries of their data, called Merkle trees, so a node restored from an old snapshot becomes correct without waiting to be read. Neither part exists in the code yet.

## Scene 5: Other open items (50 s)
**On screen:** list: dynamic membership, tombstone garbage collection, load test.
**Narration:** Other items are open too. Nodes cannot join or leave while running. Deleted entries, called tombstones, are never cleaned up. And there is no load test. The only failure we measured end to end is one stopped node.

## Scene 6: Closing (15 s)
**Narration:** Say where it is weak, and what comes next. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
