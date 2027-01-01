# Compaction in place, and when a tombstone may go

Status: accepted

## Context

A delete appends a tombstone, 48 bytes that say "this shard is gone". The bytes of the shard stay until a compaction copies the living records to a new file. The question
that breaks many such stores: when may the tombstone itself be thrown away? Too early, and after a restart the scan finds the old record and no tombstone: deleted data is
back. Never, and the files fill with tombstones.

## Options

| Option | Can deleted data return? | Cost |
|---|---|---|
| Drop tombstones at any compaction | yes, if an older file still has the record | none |
| Drop them after a fixed time (10 days) | yes, if a compaction is late | simple, wrong under load |
| Keep them for ever | no | files that never shrink |
| Copy the living records to the end of the log | no, but order between files is lost: a copied record looks newer than its tombstone | needs sequence comparisons everywhere |
| **Rewrite each file under its own number, and drop a tombstone only when all older files are clean** | no | one number per file |

## Decision

A compaction of volume 5 writes `volume-000005.dat.compact` and renames it over volume 5. The order of the log stays: whatever is in a lower volume is older. The header of the new file
stores `cleanAsOf`, the sequence number at the start of the compaction: every record that was dead at that moment is gone from this file.

A tombstone with sequence s may go if each older volume either has no dead records, or has `cleanAsOf` ≥ s.

Volumes are compacted when at least half of their bytes are garbage. Copied records keep their stored checksum even if the data is damaged, so that damage is not made to look valid.

## Consequences

- A test with 1,500 random puts, repairs, deletes, compactions and restarts per seed compares the store with a plain map after every restart. A second test builds the exact trap.
- With the limit at one half, copying costs at most one byte for each byte won.
- A crash during the copy leaves the old file complete; the unfinished one is deleted at the start. The rename is atomic.
- Readers that found the shard before the rename finish on the old file, because the open file stays readable until it is closed. After that they look the shard up again.
- Files become smaller but not fewer. A disk whose objects are mostly short-lived ends with many small files; merging neighbours would be the next step.

## When to choose differently

- **Data with a common end of life** (logs kept for 30 days): put data with the same end into the same volume and delete the whole file, without copying.
- **If secure erasure is required:** encrypt each object with its own key and delete the key; the bytes may then wait for the compaction.
