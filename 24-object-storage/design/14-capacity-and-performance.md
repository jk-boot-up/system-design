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

Ten containers share four processors and one disk. The Mac was in low power mode and short of memory at the time, so read these numbers as a lower edge and compare them with each other. All three runs are in
[results.md](../tests/performance/results.md); this is the third, on warm servers:

| Phase | Clients | Requests a second | MB/s | p50 ms | p95 ms | p99 ms | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| write 16 KiB, three copies | 16 | 239 | 3.9 | 55.2 | 138.4 | 240.6 | 0 |
| read 16 KiB | 16 | 1,727 | 28.3 | 7.6 | 20.0 | 32.6 | 0 |
| list 100 names | 8 | 2,166 | | 3.0 | 8.4 | 14.0 | 0 |
| write 8 MiB, 4+2 | 4 | 7 | 54.6 | 581.3 | 1,280.6 | 1,490.1 | 0 |
| read 8 MiB | 4 | 21 | 174.2 | 155.9 | 485.9 | 651.9 | 0 |
| read 8 MiB, one node stopped | 4 | 8 | 71.2 | 330.2 | 1,020.6 | 1,380.0 | 0 |

**Small reads meet the goal** of 99% below 100 ms in the third run with 33 ms. In the run before, on servers that were not warm yet, it was 128 ms.

**A small write is seven times slower than a small read.** It is three appends with a disk sync each, on one disk, and then a commit with a sync of its own. 239 writes are 717 shards and 239 commits a second.

**A large write waits for the disk as well.** 8 MiB become 12 shards, so 55 MB/s from the clients are 82 MB/s on the disk. The code is not in the way: one core computes parity for 740 MB/s.

**Without one node, reads go on without a single error.** How fast depends on the moment. In the second run the remaining nodes delivered 238 MB/s. In the first and third, 34 and 71 MB/s: node 4 had been silent for 20 seconds by then,
so its shards were being rebuilt at the same time, with the same disk and the same processors. Real clusters wait 15 minutes, so that a restart does not start a rebuild.

## What the load test found

The first version passed every test. Under load both gateways were killed, again and again. What was behind it:

1. **Bytes that nobody counted.** The gateway counts what its requests hold and refuses more than the budget. But the HTTP client of Java copies a byte array before it sends it, so each shard existed twice. Now the
   client gets a view of the one array (`OneCopy`).
2. **Downloads that stopped counting too early.** The budget was given back when a stripe had been read, not when the client had it. Many clients on slow lines could have filled the memory. The bytes now stay counted until they are sent.
3. **More than half of the memory for the heap.** With 55% of 320 MB, 144 MB were left for everything else, and that needs about 200: classes, compiled code, threads, and for moments the compiler. Now the heap has 129 of 416 MB, and the
   highest use in three runs was 365 of 436 million bytes.
4. **A node that was back and not seen.** Java remembers for ten seconds that a name had no address. One gateway already used the returned node, the other did not, and its audit reported "nothing to remove" although it had not been able to ask. It now
   remembers for one second, and the audit names the nodes it could not ask.

The general lesson from the first two: *a limit is only as good as the counting behind it.*

## Growth

**At 10 times (10 PB, 20 billion objects).** The metadata no longer fits one primary: 10 TB, and 7,000 commits per second at the peak. Split by bucket and key range into 16 to 32 databases. The code touches one bucket and one key per transaction, so
only the choice of the database is new. Events keep their order per database. Nodes: about 1,200 disks; rank zones and racks before disks, and record placement groups and not six nodes per stripe.

**At 100 times (100 PB, 200 billion objects).** 12,000 disks lose 240 a year: a disk nearly every 36 hours, so repair never stops. A wider code pays: 10+4 needs 1.4 and not 1.5 bytes per byte, which saves 10 PB of disk,
and it survives four losses. Small objects are packed into shared stripes, because 200 billion index entries are the real cost. The audit, which today asks for every shard, works on ranges and remembers how far it came.

**What would be changed first here**, in this order: a hint file for a fast start of the node; checksums per 64 KiB for small ranges; the vector instructions for the code; a rebalancer.
