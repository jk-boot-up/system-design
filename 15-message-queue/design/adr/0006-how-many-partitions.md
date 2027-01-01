# 0006 How many partitions

## Context

A partition is the unit of order, of parallel reading, and of placement. The number is fixed when the topic is created, because a change moves keys to other partitions and breaks their order at that moment.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| One | total order | one consumer, one leader: the end of growth |
| A few per broker | enough for the brokers | the consumers may need more |
| **From the consumers: peak ÷ what one consumer handles, with room** | never the limit for a few years | the speed of a consumer must be known or measured |
| Thousands, to be safe | never has to be changed | see below |

## Decision

Calculate from the consumers. Peak 185,000 messages per second, one consumer handles 5,000 when it writes to its database in batches: 37 partitions at least. 48 leaves a third of room and divides evenly among 2, 3, 4, 6, 8, 12, 16 and 24 members and among 6 brokers.

If a consumer handles each message alone in 2 ms, it reaches 500 per second and the same calculation gives 370. The answer is then not 370 partitions but batches in the consumer.

What one partition costs here:

| | Per partition and copy |
|---|---|
| Files | 3 per closed segment, 2 for the active one |
| Memory for the index | 256 KB per 64 MB of log, mapped, not in the heap |
| At a failover | one record in the journal, forced to disk, per partition the dead broker led |
| At a restart | one segment to scan, 64 MB at most |
| In the producer | one open batch of up to 64 KB, and **smaller batches**: the same messages spread over more partitions |

The scan is the hard limit: a broker with 1,000 copies may have to read 1,000 × 64 MB = 64 GB after a crash, more than two minutes at 500 MB/s. With many partitions the segments must be smaller.

## Consequences

- The hash of the key decides the partition, so one dominant key stays on one partition, whatever the number.
- 256 is the largest number this version accepts for one topic.

## When to choose differently

Without keys there is no order to break, and the number can be raised at any time. If total order is a real requirement (a ledger, a sequencer), one partition is the right answer, and the consumer must be made fast instead.
