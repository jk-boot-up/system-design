# Decision records

Each record says what was decided, what else was possible, what each option costs, and when the other answer would be right.

| Record | In one line |
|---|---|
| [Erasure coding for large data, copies for small](0001-erasure-coding-and-copies.md) | 4+2 costs 1.5 bytes per byte; three copies cost 3 |
| [Append-only volume files](0002-append-only-volumes.md) | one append and one sync per shard, whatever the number of shards |
| [Metadata in one relational database](0003-metadata-in-a-relational-database.md) | the commit of a name is one transaction, so every read is current |
| [Placement by rendezvous hashing, written down](0004-placement.md) | computed when writing, looked up when reading |
| [A write is safe with k + 1 shards](0005-write-quorum.md) | a slow or dead node does not stop writes |
| [One checksum from the gateway to the disk and back](0006-checksums-scrub-repair.md) | wrong bytes are never delivered, and damage is found before it matters |
| [Compaction in place, and when a tombstone may go](0007-compaction-and-tombstones.md) | a deleted shard must not come back |
| [Plain JDK for the node, Spring for the gateway, the code by hand](0008-runtime-and-codec.md) | seven nodes of 144 MB on one laptop |
| [The shape of S3, with real signatures and JSON](0009-api-shape.md) | curl can talk to it without a library |
