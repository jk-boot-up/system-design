# 5. Garbage collection safely

Length: about 6 minutes (about 780 words). Checked against: [ADR 0005](../adr/0005-gc-advisory-lock.md), [15 runbooks](../15-runbooks.md), `service/SyncService.java` (`gc`), `store/SyncStore.java` (`collectGarbage`, `gcLockShared`, `gcLockExclusive`, `pruneVersions`), `application.yml` (`gc-interval: 10m`, `gc-grace: 1h`, `keep-versions: 20`), test `onlyTheLastFewVersionsAreKeptAndGarbageCollectionFreesUnsharedChunks`.
Acronyms spelled out: SQL, GIN, API.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Deleting data is the dangerous part of storage. Delete too little, and the bill grows. Delete one chunk too many, and a file is broken for ever.

## Scene 2: What is garbage (80 s)
**On screen:** INPUT: a file at version 25, `keep-versions: 20` → versions 1 to 5 pruned at the commit. Chunks used only by those versions are now referenced by no version. RESULT: candidates for collection.
**Narration:** Here is the input. A file reaches version twenty five. Only twenty versions are kept, so the first five are pruned during the commit. Chunks used only by those versions are now referenced by nothing. [pause] They are garbage. They also include chunks that were uploaded, and never committed. The next step is to remove them from storage.

## Scene 3: The race (110 s)
**On screen:** INPUT: GC finds chunk X unreferenced. At the same moment a commit has just verified X exists, and is about to insert a version that uses X. GC deletes X. Commit inserts → a version pointing to a deleted chunk. RESULT: a broken file.
**Narration:** Here is the danger. The collector finds a chunk that nothing uses. At that moment, a commit has just checked the chunk exists, and is about to insert a version that uses it. [pause] The collector deletes the chunk. The commit finishes. Now a version points to a chunk that is gone. The file cannot be downloaded. A grace period helps, but a race at the edges can still happen.

## Scene 4: One lock, two modes (120 s)
**On screen:** `pg_advisory_xact_lock_shared(7001)` in every chunk upload and every commit. `pg_advisory_xact_lock(7001)` in GC. Shared locks do not block each other; the exclusive lock waits for all of them and blocks new ones.
**Narration:** The cure is a lock with two modes. Every upload and every commit takes the lock in shared mode. Many can hold it at once, so writers do not wait for each other. [pause] The collector takes it in exclusive mode. It waits until all current uploads and commits finish, and while it runs, new ones wait. [pause] So the collector sees a still picture. If a chunk is unreferenced and old, no commit is in the middle of using it. The race cannot happen. And since the collector runs every ten minutes and is short, writers wait only a moment.

## Scene 5: The collection query (70 s)
**On screen:** `DELETE FROM chunks WHERE last_used_at < now − 1 h AND NOT EXISTS (SELECT 1 FROM versions WHERE hashes @> ARRAY[chunk])` → returns hashes → bytes deleted from storage. A failed byte delete is logged: an orphan wastes space, nothing more.
**Narration:** The query removes chunks not used for an hour, and not found in any version. The deleted hashes are returned, and the bytes are removed from storage. If a byte delete fails, it is logged. An orphan blob wastes space, and breaks nothing, because the row is already gone.

## Scene 6: The test and the runbook (60 s)
**On screen:** test: versions pruned to the last few; a chunk shared with a live version survives; unshared chunks are collected. Runbook: a long GC blocks writers, so run it less often; to pause, set `sync.gc-interval` very large; watch `GET /stats`.
**Narration:** The test checks both sides. Only the last few versions are kept. A chunk shared with a live version survives. An unshared one is collected. The runbook warns that a very long collection blocks writers, so run it less often. To pause it, set the interval very large. And watch the stored bytes through the admin stats call.

## Scene 7: At larger scale (30 s)
**On screen:** at very large scale: shard the lock by hash prefix; reference counts.
**Narration:** At very large scale one lock is too coarse. The plan is to split it by hash prefix, and to move to reference counts. That is written down, not built.

## Scene 8: Closing (15 s)
**Narration:** Delete only what you can prove is unused. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
