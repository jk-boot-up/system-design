# Database design

There are two stores with their own formats: tables for the names, volume files for the bytes.

## Tables

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--tables.dark.svg">
  <img alt="Tables diagram" src="diagrams/database-design--tables.light.svg">
</picture>

**Why a blob between version and stripes?** An upload in parts makes one blob per part. Completing it writes rows in `object_part` and moves no bytes: joining a thousand parts takes as long as writing a thousand small rows.

**Why one row per stripe and not per shard?** The six places always change and are always read together. As arrays they take one row of about 150 bytes for 4 MiB; as rows they would be six rows with six keys.

## Indexes, and the question that each answers

| Index | Question |
|---|---|
| `object_latest` (bucket, key) where latest, unique | GET by key; listing in order; and there can be only one latest |
| `object_history` (bucket, key, id descending) | all versions of a key |
| `object_idempotency` (bucket, key, idempotency key), unique | was this request already done? |
| `stripe` primary key (blob, seq) | the stripes 17 to 20 of a blob |
| `stripe_by_node` (GIN on nodes) | everything on node 4, when it is lost |
| `blob_to_clean` where state is not LIVE | what to clean; the many living blobs are not in it |
| `repair_order` (margin, created_at) | the weakest stripe first |

The key column has the collation "C". Its order is that of the bytes. With a language collation, the order would depend on the version of a library of the operating system, and an update could break the index.

## Locks

A commit takes a share lock on the bucket row, then an advisory lock on bucket and key. Writers of the same key wait for each other; all others do not. Deleting a bucket takes the exclusive lock, so no object can slip into
a bucket that is being deleted. Completing an upload locks the upload row first. This fixed order excludes deadlocks.

The repair of a stripe takes a share lock on the blob. A delete changes the blob row, so it waits for the repair or makes it fail. In the second case the repairer removes the shard it has just written.

## Volume files

A volume has a header of 32 bytes, then records one after another, each filled up to a multiple of 8 bytes.

| Offset | Bytes | Field |
|---|---|---|
| 0 | 4 | magic number "OBJR" |
| 4 | 1 | 1 shard, 2 tombstone |
| 5 | 1 | index of the shard in the stripe |
| 6 | 2 | not used |
| 8 | 16 | blob id |
| 24 | 4 | number of the stripe |
| 28 | 4 | length of the data |
| 32 | 8 | sequence number of the node |
| 40 | 4 | CRC-32C of the data |
| 44 | 4 | CRC-32C of the 44 bytes before |
| 48 | n | data |

The header of the file holds the volume number and `cleanAsOf`, the sequence number up to which all garbage has been removed ([decision](adr/0007-compaction-and-tombstones.md)).

## Growth and cleaning

Events and closed uploads are deleted after 7 days. Blobs leave the table when their delete tasks have been written. Versions stay until somebody deletes them. The largest table is `stripe`; when it no longer fits, it is split by
blob id, because every access except "everything on node 4" knows the blob.
