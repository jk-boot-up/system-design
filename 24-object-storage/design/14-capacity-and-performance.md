# Capacity and performance

## From users to machines

Assume 10 million users. Each stores 100 MB, uploads 2 objects a day and reads 20. The average object has 500 KB.

| Question | Arithmetic | Result |
|---|---|---|
| User data | 10,000,000 × 100 MB | 1 PB |
| On disk with 4+2 | 1 PB × 1.5 | 1.5 PB |
| Disks of 16 TB, filled to 80% | 1.5 PB / (16 TB × 0.8) | 118 |
| Writes | 20,000,000 / 86,400 s | 231 per second, 700 at the peak (3 times) |
| Reads | 200,000,000 / 86,400 s | 2,315 per second, 7,000 at the peak |
| Outgoing traffic at the peak | 7,000 × 500 KB | 3.5 GB/s, 28 Gbit/s |
| Gateways with 10 Gbit/s, used to one half | 28 / 5 | 6, plus 2 in reserve |
| Objects | 1 PB / 500 KB | 2 billion |
| Stripe rows: one per object, since 500 KB is below 4 MiB | 2 billion × 150 bytes | 300 GB |
| Version and part rows | 2 billion × 350 bytes with indexes | 700 GB |
| Disk syncs at the peak | 700 objects × 6 shards | 4,200 per second, 36 per disk |

Two things stand out. **The average object is smaller than a stripe**, so the number of objects and not the number of bytes decides the size of the metadata: 1 TB, which is at the upper end of what one PostgreSQL primary
should hold. And **the disks are idle on average**: capacity and not speed decides their number. That is typical for an object store, and the reason why wide codes are attractive.

## Repair

One disk of 16 TB, 80% full, holds 12.8 TB. To rebuild it, four times as much must be read: 51 TB. If each of the other 117 disks gives 20 MB/s, this takes 51 TB / 2.34 GB/s = 6.1 hours. The durability figures in the
[decision record](adr/0001-erasure-coding-and-copies.md) use 6 hours.

With 2% failures a year, 118 disks lose 2.4 per year. Each costs 51 TB of traffic inside the cluster, or about 120 TB per year. Spread over the year that is 4 MB/s: nothing. The short peak is what has to be limited, and the
repairer does so by working on only four shards at a time per instance.

## Measured here

MEASURED

## Growth

**At 10 times (10 PB, 20 billion objects).** The metadata no longer fits one primary: 10 TB, and 7,000 commits per second at the peak. Split by bucket and key range into 16 to 32 databases. The code touches one bucket and one key per transaction, so
only the choice of the database is new. Events keep their order per database. Nodes: about 1,200 disks; rank zones and racks before disks, and record placement groups and not six nodes per stripe.

**At 100 times (100 PB, 200 billion objects).** 12,000 disks lose 240 a year: a disk nearly every 36 hours, so repair never stops. A wider code pays: 10+4 needs 1.4 and not 1.5 bytes per byte, which saves 10 PB of disk,
and it survives four losses. Small objects are packed into shared stripes, because 200 billion index entries are the real cost. The audit, which today asks for every shard, works on ranges and remembers how far it came.

**What would be changed first here**, in this order: a hint file for a fast start of the node; checksums per 64 KiB for small ranges; the vector instructions for the code; a rebalancer.
