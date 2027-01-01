# High-level design

## The idea in five sentences

Bytes and names are kept apart. The gateway cuts an object into stripes, codes each stripe into six shards, and puts them on six storage nodes in three zones. When enough shards are on disk, one database
transaction makes the object visible under its name. A reader looks up the name, fetches four shards per stripe, and calculates what is missing. In the background, damaged and lost shards are written anew,
and garbage is removed.

## Parts

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/high-level-design--parts.dark.svg">
  <img alt="Parts diagram" src="diagrams/high-level-design--parts.light.svg">
</picture>

**object-gateway** (Java 25, Spring Boot 4.2) checks signatures, cuts and codes data, chooses nodes, and commits. It keeps no state, so any number can run. The same program holds the maintenance jobs:
node watcher, repairer, cleaner, auditor. A switch turns them off for instances that serve users.

**storage-node** (Java 25, only the JDK) keeps shards in append-only volume files and an index in memory. It checks checksums, scrubs itself and compacts its files. It does not know what an object is, and it never
calls anybody.

**PostgreSQL** holds the metadata. It decides who wins when two writers meet.

## A write

1. The gateway checks the signature, the bucket and its owner.
2. It inserts a blob row in the state `PENDING`. This is the note that lets the cleaner find leftovers.
3. It reads 4 MiB, computes two parity shards and six checksums, and sends six shards at once. Meanwhile it reads the next 4 MiB.
4. Each node appends its shard, syncs, and confirms. Five confirmations are enough.
5. In one transaction the blob becomes `LIVE`, the stripes are recorded, the new version becomes the latest and the old one becomes garbage.
6. Only now the client gets its 200.

The order matters. If the name were committed first, a crash would leave a name without bytes: a lost object. This way round, a crash leaves bytes without a name: garbage that can be collected.

## A read

1. The gateway finds the latest version, its parts and its stripes. A range needs only the stripes that it touches.
2. For each stripe it asks the nodes that hold the data shards. No calculation is needed, because the data shards are the data.
3. If a node is down, a checksum is wrong, or a shard takes longer than 300 ms, it asks for others. Any four of six are enough.
4. It compares each shard with the checksum in the stripe row and sends the bytes on.

## Small objects

An object of at most 128 KiB is one stripe with the scheme 1+2: three identical shards in three zones. A reader asks one of them at random. All other code is the same, because a Reed–Solomon code with one data shard
is replication.

## What happens in the background

| Job | How often | What it does |
|---|---|---|
| Watch | each second | asks all nodes for a sign of life; silent for 5 s: down; for 15 min: lost, and its shards get repair tasks |
| Repair | each second, if there is work | rebuilds shards, the weakest stripes first |
| Clean | every 5 s | aborts old uploads, removes shards of deleted and abandoned blobs |
| Audit | every 10 min | compares metadata and nodes in both directions |
| Scrub | on each node, all the time at 8 MB/s | reads all shards and compares checksums |
| Compaction | on each node, every 30 s | rewrites volumes that are at least half garbage |

All jobs can run on several gateways at once. Tasks are rows that are claimed with `for update skip locked`; the audit takes a lease, so only one runs at a time.

## The decisions behind it

The main ones are [erasure coding for large data and copies for small](adr/0001-erasure-coding-and-copies.md), [append-only volume files](adr/0002-append-only-volumes.md), and
[metadata in one relational database](adr/0003-metadata-in-a-relational-database.md). Each record says what would change our mind.
