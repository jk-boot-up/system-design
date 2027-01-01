# Append-only volume files

Status: accepted

## Context

A storage node holds many shards: a 4 TB disk full of 16 KiB copies holds about 244 million. They are written once, read whole, and deleted later. The node must
find a shard with as few disk accesses as possible, and a confirmed write must survive a power cut.

## Options

| Option | A write costs | A cold read costs | Problem |
|---|---|---|---|
| One file per shard | create, write, sync file, sync directory | directory, inode, data: up to 3 accesses | 244 million inodes; walking them for a scrub takes days |
| Shards as rows in an embedded database | log, then table, then rewritten by compaction | index pages, data | every byte is written several times |
| **Few large append-only files and an index in memory** | one append, one shared sync | one access | deleted bytes stay until a compaction; the index costs memory |
| Raw disk without a file system | the same | the same | we would have to write our own allocator and tools |

## Decision

`VolumeStore` appends each shard to the active volume file (32 MiB locally, 1 GB in production) with a 48-byte header: magic number, name, length, sequence number,
checksum of the data, checksum of the header. The index is an ordered map in memory from the name to file, offset, length and checksum. After a start it is rebuilt from the
headers; there is no second file on the disk that could disagree.

A put returns after the sync. Writers that arrive while a sync is running share the next one (group commit), so 640 puts from 16 threads need far fewer
than 640 syncs; a test checks this.

## Consequences

- One read is one positioned read, and the operating system's page cache helps for free.
- The index takes about 200 bytes of heap per shard. A node with 3.8 TB of 1 MiB shards has 3.6 million of them, or about 0.7 GB; the same disk full of 16 KiB copies would
  need 46 GB. That is the limit of this design, and the reason why the small limit is not the place to put billions of tiny objects.
- Starting reads all headers: 3.6 million positioned reads. On a fast disk with 100 microseconds each that is 6 minutes. A hint file written when a volume is closed would cut it to seconds; the
  code does not have one, and the start-up probe in Kubernetes allows ten minutes.
- Damage in one header costs one record. The scan looks for the next intact header, because records start at multiples of 8 bytes and a header proves itself with
  its checksum.

## When to choose differently

- **Few, huge objects** (backups of many gigabytes): plain files are fine and simpler.
- **Billions of objects of a few hundred bytes:** put them into the metadata row itself, or pack many objects into one stripe before coding.
- **Frequent overwrites in the middle of data:** this is a block store, a different problem.
